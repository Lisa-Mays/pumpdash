import SwiftUI
import PumpDashCore

/// Pump status as a grid of small cards. Every value is pre-formatted and
/// pre-tiered by the shared module; this only lays it out.
struct PumpCardsView: View {
    let display: DisplayModel

    private let columns = [GridItem(.flexible()), GridItem(.flexible())]

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Pump").font(.headline)
                Spacer()
                // Every pump number comes from its newest report, so its age is shown as prominently as the values.
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text("PUMP DATA").font(.caption2.weight(.medium)).tracking(0.6)
                        .foregroundStyle(.secondary)
                    Text(display.pumpDataText).font(.body.weight(.semibold).monospacedDigit())
                        .foregroundStyle(Theme.levelColor(display.pumpDataLevel))
                }
            }
            LazyVGrid(columns: columns, spacing: 10) {
                card("Insulin", display.insulinText, "drop.fill", level: display.insulinLevel)
                card("Battery", display.batteryText, "battery.75percent", level: display.batteryLevel)
                card("IOB", display.iobText, "clock.arrow.circlepath")
                card("Basal", display.basalText, "waveform.path.ecg")
                card("Control-IQ", display.controlIqText, "cpu", sub: display.userModeText == "---" ? nil : display.userModeText)
                card("Last bolus", display.lastBolusText, "syringe", sub: display.lastBolusType.isEmpty ? nil : display.lastBolusType)
                card("Site", display.siteAgeText, "bandage")
                card("Sensor", display.cgmSessionAgeText, "sensor.tag.radiowaves.forward")
            }
            // Last-known values are dimmed when old or when the link is down.
            .opacity(display.pumpIsStale ? 0.55 : 1)
            if !display.extendedBolusText.isEmpty {
                Label(display.extendedBolusText, systemImage: "timer")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            if !display.pumpNoteText.isEmpty {
                Text(display.pumpNoteText)
                    .font(.footnote)
                    .foregroundStyle(display.pumpIsStale ? Color.orange : Color.secondary)
            }
        }
        .padding()
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
    }

    private func card(_ label: String, _ value: String, _ symbol: String, level: String = "Ok", sub: String? = nil) -> some View {
        HStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.title3)
                .foregroundStyle(Theme.levelColor(level))
                .frame(width: 28)
            VStack(alignment: .leading, spacing: 2) {
                Text(label).font(.caption).foregroundStyle(.secondary)
                Text(value)
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .foregroundStyle(Theme.levelColor(level))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                if let sub {
                    Text(sub).font(.caption2).foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(10)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 12))
    }
}
