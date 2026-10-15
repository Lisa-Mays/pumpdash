import SwiftUI

@main
struct PumpDashApp: App {
    @StateObject private var model = AppModel.shared
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                // Clinical dark look on every screen: OLED black, near-black surfaces, light text.
                // Delete this line to follow the phone's Light/Dark setting instead.
                .preferredColorScheme(.dark)
                // Data blue for everything tappable, tabs included.
                .tint(Palette.accent)
                // Finishes tips that complete outside the Tip Jar (Ask to Buy, an interrupted purchase).
                .onAppear { TipJarStore.shared.start() }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { model.becameActive() }
        }
    }
}
