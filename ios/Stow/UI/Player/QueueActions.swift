import StowKit

extension Shell {
    /// "Play next" (`next`) or "Add to queue" from a video's menu: it goes after the video
    /// playing, as on YouTube. With nothing playing it starts now, in the mini player, so the
    /// screen you're on stays.
    func queue(_ item: VideoItem, next: Bool) {
        guard playback != nil, let player, let current = player.currentId else {
            playback = PlaybackRequest(queue: [item.id], startId: item.id)
            notify(tr("Playing now"))
            return
        }
        guard current != item.id else { return }
        if next { player.playNext(item.id) } else { player.addToQueue(item.id) }
        notify(next ? tr("Plays next") : tr("Added to queue"))
    }
}
