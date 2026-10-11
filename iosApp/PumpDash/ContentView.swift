import SwiftUI
import PumpDashCore

struct ContentView: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    if let d = model.display {
                        banners
                        GlucoseHeroView(display: d)
                        GlucoseChartView(display: d, hours: model.chartHours) { model.changeWindow(hours: $0) }
                        StatsRow(display: d)
                        if d.pumpConfigured || model.tandemSignedIn {
                            PumpCardsView(display: d)
                        } else {
                            connectCard(
                                title: "Connect your Tandem pump",
                                detail: "Sign in on Tandem's own page. PumpDash never sees your password.",
                                button: "Sign in with Tandem"
                            ) { model.showTandemSignIn = true }
                        }
                        if !model.dexcomConfigured {
                            connectCard(
                                title: "Connect Dexcom Share",
                                detail: "Real-time readings use Dexcom Share, the same feed the Follow app reads.",
                                button: "Add Dexcom"
                            ) { model.showDexcomSignIn = true }
                        }
                        Text(d.disclaimer)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal)
                        Text(d.updatedText)
                            .font(.caption2)
                            .foregroundStyle(d.snapshotIsStale ? .orange : .secondary)
                    } else {
                        ProgressView("Starting").padding(.top, 80)
                    }
                }
                .padding()
            }
            .refreshable { await model.refresh(force: true) }
            .navigationTitle("PumpDash")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { model.showSettings = true } label: { Image(systemName: "gearshape") }
                }
                ToolbarItem(placement: .topBarLeading) {
                    if model.refreshing { ProgressView() }
                }
            }
            .sheet(isPresented: $model.showTandemSignIn) { TandemSignInView().environmentObject(model) }
            .sheet(isPresented: $model.showDexcomSignIn) { DexcomSignInView().environmentObject(model) }
            .sheet(isPresented: $model.showSettings) { SettingsView().environmentObject(model) }
        }
    }

    @ViewBuilder
    private var banners: some View {
        if model.tandemNeedsSignIn {
            banner("Your Tandem sign-in has expired.", action: "Sign in") { model.showTandemSignIn = true }
        }
        if model.dexcomNeedsSignIn {
            banner("Dexcom rejected the saved password.", action: "Update") { model.showDexcomSignIn = true }
        }
        ForEach(model.problems, id: \.self) { p in
            Label(p, systemImage: "exclamationmark.triangle")
                .font(.footnote)
                .foregroundStyle(.orange)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func banner(_ text: String, action: String, onTap: @escaping () -> Void) -> some View {
        HStack {
            Image(systemName: "person.crop.circle.badge.exclamationmark")
            Text(text).font(.footnote)
            Spacer()
            Button(action, action: onTap).buttonStyle(.borderedProminent).controlSize(.small)
        }
        .padding(12)
        .background(.orange.opacity(0.15), in: RoundedRectangle(cornerRadius: 12))
    }

    private func connectCard(title: String, detail: String, button: String, onTap: @escaping () -> Void) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.headline)
            Text(detail).font(.subheadline).foregroundStyle(.secondary)
            Button(button, action: onTap).buttonStyle(.borderedProminent)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
    }
}

/// Big number, arrow, age, one-line summary.
struct GlucoseHeroView: View {
    let display: DisplayModel

    /// Zone colour, or grey once the reading is old.
    private var heroColor: Color {
        display.readingIsStale ? Color.secondary : Theme.zoneColor(display.zoneName)
    }

    var body: some View {
        VStack(spacing: 6) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(PumpDashConfig.showMmol ? display.glucoseMmolText : display.glucoseText)
                    .font(.system(size: 72, weight: .bold, design: .rounded))
                    .foregroundStyle(heroColor)
                    .contentTransition(.numericText())
                Text(display.trendArrow)
                    .font(.system(size: 44, weight: .semibold))
                    .foregroundStyle(heroColor)
            }
            Text(PumpDashConfig.showMmol ? "mmol/L" : "mg/dL")
                .font(.caption)
                .foregroundStyle(.secondary)
            HStack(spacing: 6) {
                if display.readingIsStale && display.glucoseText != "---" {
                    Image(systemName: "clock.badge.exclamationmark").foregroundStyle(.orange)
                }
                Text(display.readingAgeText.isEmpty ? "No reading" : display.readingAgeText)
                if !display.readingClockText.isEmpty {
                    Text("·").foregroundStyle(.secondary)
                    Text(display.readingClockText)
                }
                if display.glucoseSource == "Pump" {
                    Text("via pump").font(.caption2).padding(.horizontal, 6).padding(.vertical, 2)
                        .background(Color.secondary.opacity(0.15), in: Capsule())
                }
            }
            .font(.subheadline)
            .foregroundStyle(.secondary)
            // Out of range said in words too, not by colour alone.
            if !display.zoneLabel.isEmpty {
                Text(display.zoneLabel)
                    .font(.headline)
                    .foregroundStyle(Theme.zoneColor(display.zoneName))
            }
            if !display.trendText.isEmpty {
                Text(display.deltaText.isEmpty ? display.trendText : "\(display.trendText) · \(display.deltaText)")
                    .font(.subheadline)
            }
            if !display.summaryText.isEmpty {
                Text(display.summaryText)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.top, 2)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
    }
}

struct StatsRow: View {
    let display: DisplayModel

    var body: some View {
        HStack(spacing: 12) {
            // Average and time in range always cover the last 24 hours, whatever the chart shows.
            stat("24h avg", display.averageText, unit: "mg/dL")
            stat("24h in range", display.timeInRangeText, unit: "%")
            stat("IOB", display.iobText, unit: "", dim: display.pumpIsStale)
            stat("Carbs today", display.carbsText, unit: "", dim: display.pumpIsStale)
        }
    }

    /// `dim`: a last-known value that is no longer current.
    private func stat(_ label: String, _ value: String, unit: String, dim: Bool = false) -> some View {
        VStack(spacing: 2) {
            Text(value).font(.headline.monospacedDigit())
            Text(unit.isEmpty ? label : "\(label) \(unit)").font(.caption2).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.7)
        }
        .opacity(dim ? 0.55 : 1)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 12))
    }
}
