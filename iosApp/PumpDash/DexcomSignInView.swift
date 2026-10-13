import SwiftUI

/// Dexcom Share has no web sign-in, so this is the one place PumpDash asks
/// for a password. It is sent to Dexcom once to verify, stored in the
/// Keychain, and never shown or logged.
struct DexcomSignInView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var username = ""
    @State private var password = ""
    @State private var region = "US"
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Dexcom username or email", text: $username)
                        .textContentType(.username)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("Password", text: $password)
                        .textContentType(.password)
                    Picker("Region", selection: $region) {
                        Text("United States").tag("US")
                        Text("Outside US").tag("OUS")
                        Text("Japan").tag("JP")
                    }
                } header: {
                    ListHeader(text: "Dexcom Share")
                } footer: {
                    ListFooter(text: "Sign in with the Dexcom account that wears the sensor (not a Follow or caregiver account). In the Dexcom app, turn on Share and add at least one follower — you can add yourself. PumpDash then reads the same readings your followers see, once every five minutes.")
                }
                .clinicalRow()
                if let error {
                    Section {
                        Label(error, systemImage: "exclamationmark.triangle")
                            .textRole(.callout, color: Palette.critical)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .listRowBackground(Palette.criticalSurface)
                }
                Section {
                    Button {
                        Task { await save() }
                    } label: {
                        HStack {
                            Text("Verify and save")
                            if busy { Spacer(); ProgressView() }
                        }
                    }
                    .disabled(busy || username.isEmpty || password.isEmpty)
                }
                .clinicalRow()
            }
            .clinicalList()
            .navigationTitle("Add Dexcom")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
        }
        .tint(Palette.accent)
    }

    private func save() async {
        busy = true
        error = nil
        let result = await model.saveDexcom(username: username, password: password, region: region)
        busy = false
        if let result { error = result } else { dismiss() }
    }
}
