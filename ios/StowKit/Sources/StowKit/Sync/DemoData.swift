import Foundation

/// Sample channels and videos for demo mode (see `Demo`), the same as the Android app's: public
/// music videos, so screenshots and the simulator need no sign-in.
public enum DemoData {
    private static func daysAgo(_ days: Double, from now: Date) -> Date { now.addingTimeInterval(-days * 86_400) }
    private static func thumb(_ id: String) -> String { "https://i.ytimg.com/vi/\(id)/hqdefault.jpg" }

    private static func jawed(_ now: Date) -> [Video] {
        [Video(id: "jNQXAC9IVRw", channelId: "UC4QobU6STFB0P71PMvOGN5A", channelTitle: "jawed", title: "Me at the zoo",
               publishedAt: daysAgo(0.2, from: now), thumbnailURL: thumb("jNQXAC9IVRw"), isMembersOnly: false, viewCount: 453_000_000)]
    }

    private static func rick(_ now: Date) -> [Video] {
        let channel = "UCuAXFkgsw1L7xaCfnd5JJOw"
        return [
            Video(id: "dQw4w9WgXcQ", channelId: channel, channelTitle: "Rick Astley", title: "Rick Astley - Never Gonna Give You Up (Official Video)",
                  publishedAt: daysAgo(1.5, from: now), thumbnailURL: thumb("dQw4w9WgXcQ"), isMembersOnly: false, viewCount: 1_850_000_000),
            Video(id: "yPYZpwSpKmA", channelId: channel, channelTitle: "Rick Astley", title: "Rick Astley - Together Forever (Official Video)",
                  publishedAt: daysAgo(9, from: now), thumbnailURL: thumb("yPYZpwSpKmA"), isMembersOnly: false, viewCount: 164_000_000),
            Video(id: "AC3Ejf7vPEY", channelId: channel, channelTitle: "Rick Astley", title: "Rick Astley - Cry For Help (Official Video)",
                  publishedAt: daysAgo(20, from: now), thumbnailURL: thumb("AC3Ejf7vPEY"), isMembersOnly: true, viewCount: 5_100_000),
            Video(id: "lYBUbBu4W08", channelId: channel, channelTitle: "Rick Astley", title: "Rick Astley live from the studio",
                  publishedAt: daysAgo(3, from: now), thumbnailURL: thumb("lYBUbBu4W08"), isMembersOnly: false,
                  liveStatus: "wasLive", durationSeconds: 5_400, viewCount: 48_200),
        ]
    }

    public static func channels(now: Date = .now) -> [Channel] {
        [
            Channel(id: "UC4QobU6STFB0P71PMvOGN5A", title: "jawed", handle: "@jawed", avatarURL: nil, order: 0,
                    recent: jawed(now)),
            Channel(id: "UCuAXFkgsw1L7xaCfnd5JJOw", title: "Rick Astley", handle: "@RickAstleyYT", avatarURL: nil, order: 1,
                    recent: rick(now)),
        ]
    }

    private static func yt(_ id: String, _ channelId: String, _ channel: String, _ title: String, _ seconds: Int, _ views: Int) -> Video {
        Video(id: id, channelId: channelId, channelTitle: channel, title: title, publishedAt: nil, thumbnailURL: thumb(id),
              isMembersOnly: false, durationSeconds: seconds, viewCount: views)
    }

    /// What YouTube's Home and Subscriptions would list.
    public static func youtubeFeeds(now: Date = .now) -> YouTubeFeeds {
        var together = rick(now)[1]
        together.durationSeconds = 211
        return YouTubeFeeds(
            recommended: [
                // As YouTube lists it in English: the channel wrote it in Korean (Settings › Video titles).
                yt("qrmxD0oQT94", "UCyn-K7rZLXjGl7VXGweIlcA", "백종원 PAIK JONG WON",
                   "[Hungry on Business_Washington D.C.] Chicken for Breakfast? A Hearty American Meal with Waffles", 618, 127_000),
                yt("9bZkp7q19f0", "UCrDkAvwZum-UTjHmzDI2iIw", "officialpsy", "PSY - GANGNAM STYLE(강남스타일) M/V", 252, 5_700_000_000),
                yt("kJQP7kiw5Fk", "UCLp8RBhQHu9wSsq62j_Md6A", "Luis Fonsi", "Luis Fonsi - Despacito ft. Daddy Yankee", 282, 8_900_000_000),
                yt("JGwWNGJdvx8", "UC0C-w0YjGpqDXGB8IHb662A", "Ed Sheeran", "Ed Sheeran - Shape of You (Official Music Video)", 263, 6_600_000_000),
            ],
            subscriptions: [
                together,
                yt("OPf0YbXqDm0", "UCdKDCoP9NM48pyhcKeVB7cQ", "Mark Ronson", "Mark Ronson - Uptown Funk (Official Video) ft. Bruno Mars", 271, 5_700_000_000),
            ]
        )
    }

    /// Already watched ("Together Forever").
    static let watched: Set<String> = ["yPYZpwSpKmA"]

    /// Downloads at the first launch, so Downloads has something in it.
    static func downloaded(now: Date = .now) -> Video { jawed(now)[0] }
}
