import PumpDashCore
import SwiftUI

/// Settings > About PumpDash > Acknowledgments. The text lives in the shared
/// module so iPhone and Android say the same thing.
struct AcknowledgmentsView: View {
    private let paragraphs = Acknowledgments.shared.paragraphs

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: Spacing.m) {
                    ForEach(Array(paragraphs.enumerated()), id: \.offset) { _, paragraph in
                        Text(paragraph)
                            .textRole(.body)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(.vertical, Spacing.xs)
            } header: {
                ListHeader(text: Acknowledgments.shared.TITLE)
            }
            .clinicalRow()
        }
        .clinicalList()
        .navigationTitle("Acknowledgments")
        .navigationBarTitleDisplayMode(.inline)
    }
}
