import PumpDashCore
import SwiftUI

/// Settings > About the numbers: where each number comes from, how current it
/// is and what is calculated. The text lives in the shared module so iPhone
/// and Android say the same thing.
struct AboutNumbersView: View {
    private let sections = AboutTheNumbers.shared.sections

    var body: some View {
        List {
            ForEach(Array(sections.enumerated()), id: \.offset) { _, section in
                Section {
                    Text(section.body)
                        .textRole(.body)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.vertical, Spacing.xs)
                } header: {
                    ListHeader(text: section.title)
                }
                .clinicalRow()
            }
        }
        .clinicalList()
        .navigationTitle("About the numbers")
        .navigationBarTitleDisplayMode(.inline)
    }
}
