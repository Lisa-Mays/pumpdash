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

/// The desktop board's window pills ("3h 6h 12h 24h"): plain labels, with the
/// chosen one on a blue-tinted pill. Each has a 44-point target around a
/// smaller visible pill.
struct PillPicker<Value: Hashable>: View {
    let title: String
    let options: [SegmentOption<Value>]
    @Binding var selection: Value

    /// Counts the user's own changes for the selection tick, as SegmentedPicker does.
    @State private var changes = 0

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: Metrics.pillRadius - 2, style: .continuous)
    }

    var body: some View {
        HStack(spacing: Spacing.tight) {
            ForEach(options) { option in
                let chosen = option.value == selection
                Button {
                    guard !chosen else { return }
                    changes += 1
                    selection = option.value
                } label: {
                    Text(option.label)
                        .font(.footnote.weight(chosen ? .semibold : .medium).monospacedDigit())
                        .lineLimit(1)
                        .fixedSize()
                        .foregroundStyle(chosen ? Palette.textPrimary : Palette.textSecondary)
                        .padding(.horizontal, Spacing.xs + Spacing.tight)
                        .padding(.vertical, Spacing.xxs + 1)
                        .background {
                            if chosen {
                                shape.fill(Palette.accentSurface)
                                    .overlay(shape.strokeBorder(Palette.accentEdge, lineWidth: 1))
                            }
                        }
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(option.spoken ?? option.label)
                .accessibilityAddTraits(chosen ? .isSelected : [])
            }
        }
        // Four pills stay on one line; past this size they would leave the card.
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
        .sensoryFeedback(.selection, trigger: changes)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(title)
    }
}
