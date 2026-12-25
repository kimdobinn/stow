import Foundation
import Testing
@testable import StowKit

/// "Play next", "Add to queue", what plays at the end, and which stream is looked up ahead.
@Suite struct PlayQueueTests {
    /// Playing a, then b and c from the list.
    let list = PlayQueue(ids: ["a", "b", "c"])

    @Test func playNextGoesStraightAfterTheVideoPlaying() {
        let one = list.playNext(current: "a", "x")
        #expect(one.ids == ["a", "x", "b", "c"])
        #expect(one.queuedAfter("a") == ["x"])
        // Another "Play next" goes before it, as on YouTube.
        let two = one.playNext(current: "a", "y")
        #expect(two.ids == ["a", "y", "x", "b", "c"])
        #expect(two.queuedAfter("a") == ["y", "x"])
        // A video further on in the list moves up instead of showing twice.
        let moved = list.playNext(current: "a", "c")
        #expect(moved.ids == ["a", "c", "b"])
        // The video playing stays where it is.
        #expect(list.playNext(current: "a", "a") == list)
    }

    @Test func addToQueueGoesAfterWhatYouQueuedBeforeTheRest() {
        let one = list.addToQueue(current: "a", "x")
        #expect(one.ids == ["a", "x", "b", "c"])
        let two = one.addToQueue(current: "a", "y")
        #expect(two.ids == ["a", "x", "y", "b", "c"])
        #expect(two.queuedAfter("a") == ["x", "y"])
        // Queued and still to come: no change.
        #expect(two.addToQueue(current: "a", "x") == two)
        // From the rest of the list, it joins the queue.
        let fromList = two.addToQueue(current: "a", "c")
        #expect(fromList.ids == ["a", "x", "y", "c", "b"])
        // Queued, but played already (behind the one playing): queued again.
        let replayed = two.addToQueue(current: "b", "x")
        #expect(replayed.ids == ["a", "y", "b", "x", "c"])
    }

    @Test func removingAndClearing() {
        let queued = list.addToQueue(current: "a", "x").addToQueue(current: "a", "y")
        let removed = queued.removing("x")
        #expect(removed.ids == ["a", "y", "b", "c"])
        #expect(removed.queuedAfter("a") == ["y"])
        let cleared = queued.clearingQueue(current: "a")
        #expect(cleared.ids == ["a", "b", "c"])
        #expect(cleared.queuedAfter("a").isEmpty)
    }

    @Test func aNewListKeepsWhatYouQueuedAndHaventWatched() {
        let queued = list.addToQueue(current: "a", "x").addToQueue(current: "a", "y")
        // Tapping another video elsewhere: its list replaces the old, the queue comes right after it.
        let new = queued.startWith(current: "a", context: ["m", "n", "o"], start: "n")
        #expect(new.ids == ["m", "n", "x", "y", "o"])
        #expect(new.queuedAfter("n") == ["x", "y"])
        // A streamed video plays on its own (a list of just it), with the queue after.
        let alone = queued.startWith(current: "a", context: ["s"], start: "s")
        #expect(alone.ids == ["s", "x", "y"])
        // Starting one that was queued: it isn't kept after itself.
        let fromQueue = queued.startWith(current: "a", context: ["x"], start: "x")
        #expect(fromQueue.ids == ["x", "y"])
        // The same list again is no change; a list without the video plays it alone; repeats go.
        #expect(list.startWith(current: "a", context: ["a", "b", "c"], start: "b") == list)
        #expect(PlayQueue().startWith(current: nil, context: ["b", "c"], start: "z").ids == ["z"])
        #expect(PlayQueue().startWith(current: nil, context: ["a", "b", "a"], start: "a").ids == ["a", "b"])
        // Nothing playing: nothing to keep.
        #expect(queued.startWith(current: nil, context: ["m"], start: "m").ids == ["m"])
    }

    @Test func theQueuePlaysOnWithoutAutoplay() {
        let queued = list.addToQueue(current: "a", "x")
        #expect(queued.nextAtEnd(current: "a", autoplay: false) == "x")
        #expect(queued.nextAtEnd(current: "a", autoplay: true) == "x")
        // After the queue, the rest of the list only with autoplay (as before there was a queue).
        #expect(queued.nextAtEnd(current: "x", autoplay: false) == nil)
        #expect(queued.nextAtEnd(current: "x", autoplay: true) == "b")
        #expect(list.nextAtEnd(current: "a", autoplay: false) == nil)
        #expect(list.nextAtEnd(current: "c", autoplay: true) == nil)
        #expect(queued.after("a") == ["x", "b", "c"])
    }

    @Test func looksUpTheNextStreamWithinAFewPlaces() {
        let order = PlayQueue(ids: ["a", "d1", "d2", "s", "t"])
        let downloads: Set<String> = ["a", "d1", "d2"]
        // Past the downloads to the first that streams.
        #expect(order.nextToLookUp(current: "a", downloaded: downloads.contains, lookedUp: { _ in false }) == "s")
        // Looked up already: nothing to do.
        #expect(order.nextToLookUp(current: "a", downloaded: downloads.contains, lookedUp: { $0 == "s" }) == nil)
        // Too far off (its links could expire first).
        let far = PlayQueue(ids: ["a", "d1", "d2", "d3", "s"])
        #expect(far.nextToLookUp(current: "a", downloaded: { $0 != "s" }, lookedUp: { _ in false }) == nil)
        // At the end, or not playing.
        #expect(order.nextToLookUp(current: "t", downloaded: { _ in false }, lookedUp: { _ in false }) == nil)
        #expect(order.nextToLookUp(current: nil, downloaded: { _ in false }, lookedUp: { _ in false }) == nil)
    }
}

/// The stream of the video that plays next, looked up while one plays.
@MainActor
@Suite struct StreamLookAheadTests {
    let fake = FakeLookup()
    let clock = TestClock()
    let cache: StreamCache

    init() {
        let fake = fake
        let clock = clock
        cache = StreamCache(now: { clock.now }) { video, _ in try await fake(video) }
    }

    private func video(_ id: String) -> Video {
        Video(id: id, channelId: "UCa", channelTitle: "A", title: id, publishedAt: nil, thumbnailURL: nil, isMembersOnly: false)
    }

    @Test func theNextVideoIsLookedUpAndThenPlaysAtOnce() async throws {
        cache.lookAhead(video("nnnnnnnnnnn"))
        #expect(await eventually { cache.cached("nnnnnnnnnnn") != nil })
        // Next: no second lookup.
        _ = try await cache.stream(video("nnnnnnnnnnn"))
        #expect(fake.calls == ["nnnnnnnnnnn"])
    }

    @Test func itGoesBeforeTheScreensAndTheyDontReplaceIt() async throws {
        fake.held = true
        // A tap's lookup (the video playing) runs: nothing else starts meanwhile.
        let playing = Task { try await cache.stream(video("ppppppppppp")) }
        #expect(await eventually { fake.calls == ["ppppppppppp"] })
        cache.lookAhead(video("nnnnnnnnnnn"))
        cache.prefetch([video("aaaaaaaaaaa")])
        cache.prefetch([video("bbbbbbbbbbb")])
        try await Task.sleep(for: .milliseconds(50))
        #expect(fake.calls == ["ppppppppppp"])
        fake.held = false
        _ = try await playing.value
        // Then the next video first, then what's on screen now.
        #expect(await eventually { cache.cached("bbbbbbbbbbb") != nil })
        #expect(fake.calls == ["ppppppppppp", "nnnnnnnnnnn", "bbbbbbbbbbb"])
    }

    @Test func droppedOrKnownIsNotLookedUp() async throws {
        _ = try await cache.stream(video("kkkkkkkkkkk"))
        cache.lookAhead(video("kkkkkkkkkkk"))
        fake.held = true
        cache.prefetch([video("aaaaaaaaaaa")])
        #expect(await eventually { fake.calls == ["kkkkkkkkkkk", "aaaaaaaaaaa"] })
        cache.lookAhead(video("nnnnnnnnnnn"))
        cache.lookAhead(nil)
        fake.held = false
        #expect(await eventually { cache.cached("aaaaaaaaaaa") != nil })
        try await Task.sleep(for: .milliseconds(50))
        #expect(fake.calls == ["kkkkkkkkkkk", "aaaaaaaaaaa"])
    }
}
