import SwiftUI

/// The Dexcom Share sign-in. Dexcom Share has no sign-in page of its own for
/// other apps, so this is the one place PumpDash asks for a password: it is
/// sent to Dexcom once to verify, kept in the Keychain on this iPhone only,
/// sent only to Dexcom, and never shown or logged.
struct DexcomSignInView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var username = ""
    @State private var password = ""
    @State private var region = "US"
    @State private var busy = false
    @State private var error: String?
    @FocusState private var field: Field?

    private enum Field { case username, password }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Dexcom username or email", text: $username)
                        .textContentType(.username)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .focused($field, equals: .username)
                        .submitLabel(.next)
                        .onSubmit { field = .password }
                    SecureField("Password", text: $password)
                        .textContentType(.password)
                        .focused($field, equals: .password)
                        .submitLabel(.go)
                        .onSubmit { Task { await save() } }
                    Picker("Account region", selection: $region) {
                        Text("United States").tag("US")
                        Text("Outside the US").tag("OUS")
                        Text("Japan").tag("JP")
                    }
                } header: {
                    ListHeader(text: "Dexcom Share")
                } footer: {
                    ListFooter(text: "Use the Dexcom account the sensor is linked to, not a follower account. In the Dexcom app, Share must be on with at least one follower. Your username and password are kept only on this iPhone and sent only to Dexcom. PumpDash is not affiliated with, endorsed by or sponsored by Dexcom, Inc.")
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
                            Text("Sign in")
                            if busy { Spacer(); ProgressView() }
                        }
                    }
                    .disabled(busy || username.isEmpty || password.isEmpty)
                }
                .clinicalRow()
            }
            .clinicalList()
            .navigationTitle("Dexcom")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
            .onAppear { field = .username }
        }
        .tint(Palette.accent)
    }

    private func save() async {
        guard !busy, !username.isEmpty, !password.isEmpty else { return }
        busy = true
        error = nil
        let result = await model.saveDexcom(username: username, password: password, region: region)
        busy = false
        if let result { error = result } else { dismiss() }
    }
}
