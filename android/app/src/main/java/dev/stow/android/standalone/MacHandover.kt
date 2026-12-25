package dev.stow.android.standalone

import dev.stow.android.i18n.tr
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source as ReadFrom
import dev.stow.android.data.Channel
import dev.stow.android.data.ChannelGroup
import dev.stow.android.data.GroupChannel
import dev.stow.android.data.RecentVideo
import dev.stow.android.data.Video
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * Up to 0.9.15 a phone could be paired with the Mac, which kept its channels, groups and watched
 * videos in Firebase. The two are separate apps now: a phone that was paired reads all that once,
 * keeps it as its own, and forgets the pairing. It only reads: nothing on the server changes.
 *
 * This file is the app's only use of Firebase. Once every paired phone has updated, it can go, with
 * the Firebase dependencies, google-services.json and the pairing keys in Prefs.
 */
class MacHandover(private val source: Source, private val target: Target) {
    /** What the Mac had: its channels in order, the groups, and the videos it sent (whether watched). */
    data class Copy(val channels: List<Channel>, val groups: List<ChannelGroup>, val sent: List<RecentVideo>) {
        /** Every video in it, the sent ones first. */
        val videos: List<Video> get() = sent.map { it.video } + channels.flatMap { c -> c.recent.map { it.video } }
        val watched: Set<String> get() = (sent + channels.flatMap { it.recent }).filter { it.watched }.mapTo(HashSet()) { it.video.id }
    }

    interface Source {
        /** Throws [NotPaired] when the server won't show it to this phone, anything else when it can't be reached. */
        suspend fun read(): Copy
        /** Forgets the phone's anonymous sign-in to the server. */
        fun signOut()
    }

    interface Target {
        /** Keeps the copy, saved to disk by the time it returns. */
        suspend fun adopt(copy: Copy)
        fun forgetPairing()
    }

    class NotPaired : Exception("This phone isn't paired with the Mac.")

    enum class Result { DONE, NOT_PAIRED, LATER }

    /** [Result.LATER] leaves the pairing as it is, to try again. */
    suspend fun run(): Result {
        val copy = try {
            source.read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotPaired) {
            // Unpaired on the Mac: there's nothing to hand over.
            end()
            return Result.NOT_PAIRED
        } catch (e: Exception) {
            Logs.w("Couldn't read the Mac's channels yet: ${e.message}")
            return Result.LATER
        }
        target.adopt(copy)
        end()
        Logs.i("Took over ${copy.channels.size} channels and ${copy.groups.size} groups from the Mac")
        return Result.DONE
    }

    private fun end() {
        target.forgetPairing()
        runCatching { source.signOut() }
    }

    companion object {
        /**
         * `existing` with the Mac's channels (in its order, with their recent videos, their uploads and
         * past streams counted as read just now so they aren't all fetched at once) and groups merged in.
         * What's already there comes first; nothing is repeated.
         */
        fun adopt(existing: StandaloneState, channels: List<Channel>, groups: List<ChannelGroup>, now: Long): StandaloneState {
            val known = existing.channels.mapTo(HashSet()) { it.id }
            val added = channels.filter { known.add(it.id) }
            val followed = existing.channels + added.map { FollowedChannel(it.id, it.title, it.handle, it.avatarUrl, now) }
            val recent = existing.recentVideos.toMutableMap()
            val fetchedAt = existing.fetchedAt.toMutableMap()
            for (channel in added) {
                val target = followed.first { it.id == channel.id }
                recent[channel.id] = Merge.recent(recent[channel.id].orEmpty(), channel.recent.map { it.video }, target, now)
                fetchedAt[channel.id] = (fetchedAt[channel.id] ?: FetchedAt()).copy(uploads = now, streams = now)
            }
            val groupIds = existing.groups.mapTo(HashSet()) { it.id }
            val mergedGroups = existing.groups.map { mine ->
                val theirs = groups.firstOrNull { it.id == mine.id } ?: return@map mine
                mine.copy(channels = (mine.channels + theirs.channels).distinctBy { it.id })
            } + groups.filter { groupIds.add(it.id) }
            return existing.copy(channels = followed, recentVideos = recent, fetchedAt = fetchedAt, groups = mergedGroups)
        }
    }

    /** The Firestore layout the Mac wrote: channels/{id}, videos/{id} and shared/phone. */
    class Firebase : Source {
        private val auth by lazy { FirebaseAuth.getInstance() }
        private val db by lazy { FirebaseFirestore.getInstance() }

        override suspend fun read(): Copy {
            val uid = auth.currentUser?.uid ?: throw NotPaired()
            return try {
                Copy(
                    db.collection("channels").get(ReadFrom.SERVER).await().documents.map(::channel).sortedBy { it.order },
                    groups(db.collection("shared").document("phone").get(ReadFrom.SERVER).await()),
                    db.collection("videos").get(ReadFrom.SERVER).await().documents.map { RecentVideo(video(it.data.orEmpty(), it.id, null, null), it.getBoolean("watched") ?: false) },
                )
            } catch (e: FirebaseFirestoreException) {
                // A read can be refused for a moment: only a phone that isn't a member any more is refused for good.
                if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED && !isMember(uid)) throw NotPaired() else throw e
            }
        }

        private suspend fun isMember(uid: String): Boolean = try {
            db.collection("members").document(uid).get(ReadFrom.SERVER).await().exists()
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) false else throw e
        }

        override fun signOut() = auth.signOut()

        private fun channel(doc: DocumentSnapshot): Channel {
            val title = doc.getString("title") ?: doc.id
            val recent = maps(doc.get("recent")).mapNotNull { entry ->
                val id = entry["id"] as? String ?: return@mapNotNull null
                RecentVideo(video(entry, id, doc.id, title), entry["watched"] as? Boolean ?: false)
            }
            return Channel(doc.id, title, doc.getString("handle"), doc.getString("avatarURL"), doc.getLong("order")?.toInt() ?: 0, recent)
        }

        private fun video(entry: Map<String, Any?>, id: String, channelId: String?, channelTitle: String?) = Video(
            id = id,
            channelId = channelId ?: entry["channelId"] as? String ?: "",
            channelTitle = channelTitle ?: entry["channelTitle"] as? String ?: "",
            title = entry["title"] as? String ?: id,
            publishedAt = (entry["publishedAt"] as? com.google.firebase.Timestamp)?.toDate(),
            thumbnailUrl = entry["thumbnailURL"] as? String,
            isMembersOnly = entry["isMembersOnly"] as? Boolean ?: false,
            liveStatus = entry["liveStatus"] as? String,
            durationSeconds = (entry["duration"] as? Number)?.toLong(),
        )

        private fun groups(doc: DocumentSnapshot): List<ChannelGroup> = maps(doc.get("groups")).mapNotNull { group ->
            val id = group["id"] as? String ?: return@mapNotNull null
            ChannelGroup(id, group["name"] as? String ?: tr("Group"), maps(group["channels"]).mapNotNull { channel ->
                val channelId = channel["id"] as? String ?: return@mapNotNull null
                GroupChannel(channelId, channel["title"] as? String ?: channelId)
            })
        }

        @Suppress("UNCHECKED_CAST")
        private fun maps(value: Any?): List<Map<String, Any?>> = (value as? List<Any?>).orEmpty().mapNotNull { it as? Map<String, Any?> }
    }
}
