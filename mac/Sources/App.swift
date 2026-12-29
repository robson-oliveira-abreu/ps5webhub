import SwiftUI

@main
struct PS5WebHubApp: App {
    init() { raiseFileLimit() }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
        .defaultSize(width: 1020, height: 780)
    }
}

enum Palette {
    static let bg = Color(red: 0.043, green: 0.059, blue: 0.102)
    static let panel = Color(red: 0.078, green: 0.106, blue: 0.176)
    static let panel2 = Color(red: 0.106, green: 0.137, blue: 0.220)
    static let line = Color(red: 0.149, green: 0.188, blue: 0.294)
    static let txt = Color(red: 0.902, green: 0.922, blue: 0.961)
    static let muted = Color(red: 0.545, green: 0.592, blue: 0.702)
    static let accent = Color(red: 0.310, green: 0.549, blue: 1.0)
    static let ok = Color(red: 0.208, green: 0.816, blue: 0.498)
}
