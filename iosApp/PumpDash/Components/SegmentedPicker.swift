import SwiftUI

/// One choice among a few, as a native segmented control sized to its
/// content (it grows with Dynamic Type instead of clipping a fixed width).
struct SegmentOption<Value: Hashable>: Identifiable {
    let value: Value
    let label: String
    /// What VoiceOver says for the segment: "3 hours" for "3h".
    var spoken: String? = nil
    var id: Value { value }
}

struct SegmentedPicker<Value: Hashable>: View {
    let title: String
    let options: [SegmentOption<Value>]
    @Binding var selection: Value

    /// Counts the user's own changes, so a picker bound to the same value on
    /// another tab never ticks when this one changes.
    @State private var changes = 0

    private var choice: Binding<Value> {
        Binding(get: { selection }, set: { new in
            if new != selection { changes += 1 }
            selection = new
        })
    }

    var body: some View {
        Picker(title, selection: choice) {
            ForEach(options) { option in
                Text(option.label)
                    .accessibilityLabel(option.spoken ?? option.label)
                    .tag(option.value)
            }
        }
        .pickerStyle(.segmented)
        .fixedSize()
        // The one haptic in the app: a light tick when a choice changes, as system pickers do.
        .sensoryFeedback(.selection, trigger: changes)
        .accessibilityLabel(title)
    }
}
