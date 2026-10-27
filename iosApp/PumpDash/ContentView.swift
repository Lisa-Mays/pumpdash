import SwiftUI

/// The four primary destinations. Raw values are stored, so keep them stable.
enum AppTab: String, Hashable {
    case home, trends, pump, history
}

/// Root: native tab navigation. Each tab keeps its own navigation stack, so
/// switching tabs never resets where you were. Every tab reads the one
/// AppModel; nothing here starts, repeats or changes polling. The sign-in and
/// Settings sheets are presented by RootView, whichever tab is showing.
/// In Demo Mode every tab carries the DEMO bar under its navigation bar.
/// On a wide screen the tabs move to a sidebar, where iOS 27 offers one.
struct ContentView: View {
    @EnvironmentObject private var model: AppModel
    @SceneStorage("selectedTab") private var tab: AppTab = .home

    var body: some View {
        if #available(iOS 27.1, *) {
            tabs.defaultTabBarPlacement(.sidebar)
        } else {
            tabs
        }
    }

    private var tabs: some View {
        TabView(selection: $tab) {
            NavigationStack {
                HomeView().demoBanner()
            }
            .tabItem { Label("Home", systemImage: "house") }
            .tag(AppTab.home)

            NavigationStack {
                TrendsView().demoBanner()
            }
            .tabItem { Label("Trends", systemImage: "chart.xyaxis.line") }
            .tag(AppTab.trends)

            NavigationStack {
                PumpDetailView().demoBanner()
            }
            .tabItem { Label("Pump", systemImage: "cross.vial") }
            .tag(AppTab.pump)

            NavigationStack {
                HistoryView().demoBanner()
            }
            .tabItem { Label("History", systemImage: "clock.arrow.circlepath") }
            .tag(AppTab.history)
        }
    }
}
