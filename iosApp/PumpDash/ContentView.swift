import SwiftUI

/// The four primary destinations. Raw values are stored, so keep them stable.
enum AppTab: String, Hashable {
    case home, trends, pump, history
}

/// Root: native tab navigation. Each tab keeps its own navigation stack, so
/// switching tabs never resets where you were. Every tab reads the one
/// AppModel; nothing here starts, repeats or changes polling. Sign-in and
/// Settings sheets are presented once, from here, whichever tab is showing.
/// In Demo Mode every tab carries the DEMO bar under its navigation bar.
struct ContentView: View {
    @EnvironmentObject private var model: AppModel
    @SceneStorage("selectedTab") private var tab: AppTab = .home

    var body: some View {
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
        .sheet(isPresented: $model.showTandemSignIn) { TandemSignInView().environmentObject(model) }
        .sheet(isPresented: $model.showDexcomSignIn) { DexcomSignInView().environmentObject(model) }
        .sheet(isPresented: $model.showSettings) { SettingsView().environmentObject(model) }
    }
}
