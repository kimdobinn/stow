import Foundation

/// The play order's rules, apart from the player so they can be tested (Android's PlayQueue).
/// The order is one list of video ids, no repeats: what played before, the video playing, then
/// the queue (videos you added with "Play next" and "Add to queue"), then the rest of the list
/// you started from. Downloaded and streamed videos mix freely; a streamed one is looked up when
/// it comes up (or just before, see `nextToLookUp`).
public struct PlayQueue: Equatable, Sendable {
    /// Every video in play order.
    public private(set) var ids: [String]
    /// The videos you queued yourself (Up next shows them first).
    public private(set) var queued: Set<String>

    /// How many places ahead the next stream is looked up: the next video and a couple of
    /// downloads before it. One further off would be looked up for nothing (its links can expire
    /// before it comes up).
    public static let lookAhead = 3

    public init(ids: [String] = [], queued: Set<String> = []) {
        self.ids = ids
        self.queued = queued
    }

    /// `id` plays straight after `current` (moved there if it's elsewhere in the list).
    public func playNext(current: String?, _ id: String) -> PlayQueue {
        guard id != current else { return self }
        var rest = ids.filter { $0 != id }
        let at = current.flatMap { rest.firstIndex(of: $0) }.map { $0 + 1 } ?? 0
        rest.insert(id, at: at)
        return PlayQueue(ids: rest, queued: queued.union([id]))
    }

    /// `id` goes at the end of the queue you added (before the rest of the list), unless it's
    /// queued and still to come already.
    public func addToQueue(current: String?, _ id: String) -> PlayQueue {
        guard id != current else { return self }
        if queued.contains(id), let at = ids.firstIndex(of: id), at > (current.flatMap { ids.firstIndex(of: $0) } ?? -1) {
            return self
        }
        var rest = PlayQueue(ids: ids.filter { $0 != id }, queued: queued)
        let at = current.flatMap { rest.ids.firstIndex(of: $0) }.map { rest.queueEnd($0) } ?? rest.ids.count
        rest.ids.insert(id, at: at)
        rest.queued.insert(id)
        return rest
    }

    /// Takes `id` out of the order (Up next's "Remove from queue").
    public func removing(_ id: String) -> PlayQueue {
        PlayQueue(ids: ids.filter { $0 != id }, queued: queued.subtracting([id]))
    }

    /// Takes out the queued videos still to come ("Clear" on the queue).
    public func clearingQueue(current: String?) -> PlayQueue {
        let pending = Set(queuedAfter(current))
        return PlayQueue(ids: ids.filter { !pending.contains($0) }, queued: queued.subtracting(pending))
    }

    /// Starting `start` from a new list (`context`, which may not hold it): the new list replaces
    /// the old one, but the videos you queued that haven't played yet stay, right after `start`.
    /// Within the same list it's a jump: nothing changes.
    public func startWith(current: String?, context: [String], start: String) -> PlayQueue {
        var list = Self.distinct(context)
        if !list.contains(start) { list = [start] }
        if list == ids { return self }
        let pending = queuedAfter(current).filter { $0 != start }
        var rest = list.filter { !pending.contains($0) }
        let at = (rest.firstIndex(of: start) ?? 0) + 1
        rest.insert(contentsOf: pending, at: at)
        return PlayQueue(ids: rest, queued: Set(pending))
    }

    /// The videos after `current` that you queued, in play order (Up next shows these first).
    public func queuedAfter(_ current: String?) -> [String] {
        guard let current, let at = ids.firstIndex(of: current) else { return [] }
        return Array(ids[(at + 1)..<queueEnd(at)])
    }

    /// Everything after `current`, in play order.
    public func after(_ current: String?) -> [String] {
        guard let current, let at = ids.firstIndex(of: current) else { return [] }
        return Array(ids[(at + 1)...])
    }

    /// What plays when `current` ends: the next video when autoplay is on, else only one you
    /// queued (the queue plays through, as on YouTube; autoplay is for the rest of the list).
    public func nextAtEnd(current: String?, autoplay: Bool) -> String? {
        guard let next = after(current).first else { return nil }
        return autoplay || queued.contains(next) ? next : nil
    }

    /// The streamed video to look up while `current` plays: the first after it that isn't
    /// downloaded, within `lookAhead` places. nil when there's none, or it's looked up already.
    public func nextToLookUp(current: String?, downloaded: (String) -> Bool, lookedUp: (String) -> Bool) -> String? {
        guard let next = after(current).prefix(Self.lookAhead).first(where: { !downloaded($0) }) else { return nil }
        return lookedUp(next) ? nil : next
    }

    /// Where the queue you added ends, after the video at `current`.
    private func queueEnd(_ current: Int) -> Int {
        var at = current + 1
        while at < ids.count, queued.contains(ids[at]) { at += 1 }
        return at
    }

    private static func distinct(_ ids: [String]) -> [String] {
        var seen = Set<String>()
        return ids.filter { seen.insert($0).inserted }
    }
}
