import SwiftUI

/// The four primary destinations. Raw values are stored, so keep them stable.
enum AppTab: String, Hashable {
    case home, trends, pump, history
}

/// Root: native tab navigation. Each tab keeps its own navigation stack, so
/// switching tabs never resets where you were. Every tab reads the one
/// AppModel; nothing here starts, repeats or changes polling. Sign-in and
/// Settings sheets are presented once, from here, whichever tab is showing.
struct ContentView: View {
    @EnvironmentObject private var model: AppModel
    @SceneStorage("selectedTab") private var tab: AppTab = .home

    var body: some View {
        TabView(selection: $tab) {
            NavigationStack {
                HomeView(openPump: { tab = .pump })
            }
            .tabItem { Label("Home", systemImage: "house") }
            .tag(AppTab.home)

            NavigationStack {
                TrendsView()
            }
            .tabItem { Label("Trends", systemImage: "chart.xyaxis.line") }
            .tag(AppTab.trends)

            NavigationStack {
                PumpDetailView()
            }
            .tabItem { Label("Pump", systemImage: "cross.vial") }
            .tag(AppTab.pump)

            NavigationStack {
                HistoryView()
            }
            .tabItem { Label("History", systemImage: "clock.arrow.circlepath") }
            .tag(AppTab.history)
        }
        .sheet(isPresented: $model.showTandemSignIn) { TandemSignInView().environmentObject(model) }
        .sheet(isPresented: $model.showDexcomSignIn) { DexcomSignInView().environmentObject(model) }
        .sheet(isPresented: $model.showSettings) { SettingsView().environmentObject(model) }
    }
}
