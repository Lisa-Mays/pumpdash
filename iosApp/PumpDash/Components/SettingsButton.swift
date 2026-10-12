import SwiftUI

/// The gear in every tab's toolbar. Settings is a sheet, not a fifth tab.
struct SettingsButton: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        Button { model.showSettings = true } label: {
            Image(systemName: "gearshape")
        }
        .tint(Palette.textPrimary)
        .accessibilityLabel("Settings")
    }
}
