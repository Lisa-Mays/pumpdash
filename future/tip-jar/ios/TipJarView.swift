import PumpDashCore
import StoreKit
import SwiftUI
import UIKit

/// Settings > Tip Jar: four optional tips, each a Consumable in-app purchase.
/// Prices are the App Store's, in the user's currency. The wording comes from
/// the shared module so iPhone and Android say the same thing.
struct TipJarView: View {
    @ObservedObject private var store = TipJarStore.shared
    @Environment(\.purchase) private var purchase

    private let jar = TipJar.shared
    private let columns = [
        GridItem(.flexible(), spacing: Metrics.cardSpacing, alignment: .top),
        GridItem(.flexible(), spacing: Metrics.cardSpacing, alignment: .top),
    ]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.l) {
                Text(jar.intro)
                    .textRole(.body)
                    .fixedSize(horizontal: false, vertical: true)

                if let outcome = store.outcome {
                    // A new identity per outcome, so a pending tip turning into thanks is announced too.
                    TipOutcomeCard(outcome: outcome) { store.outcome = nil }
                        .id(outcome)
                }

                catalog
            }
            .padding(.horizontal, Metrics.pageInset)
            .padding(.vertical, Spacing.m)
        }
        .background(Palette.page)
        .modifier(CompactBarEdge())
        .demoBanner()
        .navigationTitle(jar.title)
        .navigationBarTitleDisplayMode(.inline)
        .task { await store.load() }
        // The last outcome belongs to this visit; the next visit starts clean.
        .onDisappear { if store.purchasing == nil { store.outcome = nil } }
    }

    @ViewBuilder
    private var catalog: some View {
        switch store.catalog {
        case .loading:
            ProgressView()
                .frame(maxWidth: .infinity, minHeight: 160)
        case .unavailable:
            VStack(alignment: .leading, spacing: Spacing.xs) {
                Text(jar.unavailable)
                    .textRole(.callout)
                    .fixedSize(horizontal: false, vertical: true)
                Button(jar.retry) { Task { await store.retry() } }
            }
        case .ready(let tips):
            LazyVGrid(columns: columns, spacing: Metrics.cardSpacing) {
                ForEach(tips) { tip in
                    TipCard(tip: tip, busy: store.purchasing == tip.id) {
                        Task { await store.tip(tip, using: purchase) }
                    }
                    .disabled(store.purchasing != nil)
                }
            }
        }
    }
}

/// One tip: its character, name and the App Store price.
private struct TipCard: View {
    let tip: TipProduct
    let busy: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: Spacing.xs) {
                TipIcon(productId: tip.option.productId)
                    .frame(width: 76, height: 76)
                Text(tip.option.title)
                    .textRole(.title)
                    .multilineTextAlignment(.center)
                ZStack {
                    // Holds the pill's width while the spinner shows.
                    Text(tip.product.displayPrice).opacity(busy ? 0 : 1)
                    if busy { ProgressView().controlSize(.small) }
                }
                .textRole(.metricInline, color: Palette.accent)
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, Spacing.xs)
                .background(Palette.accentSurface, in: Capsule())
                .overlay(Capsule().strokeBorder(Palette.accentEdge, lineWidth: 1))
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, Spacing.m)
            .padding(.horizontal, Spacing.s)
            .surface(.card)
            .contentShape(RoundedRectangle(cornerRadius: Metrics.cardRadius, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(tip.option.title) tip, \(tip.product.displayPrice)")
        .accessibilityAddTraits(.isButton)
    }
}

/// What happened to the last tip. VoiceOver reads it when it appears.
private struct TipOutcomeCard: View {
    let outcome: TipJarStore.Outcome
    let dismiss: () -> Void

    private let jar = TipJar.shared

    var body: some View {
        HStack(alignment: .center, spacing: Spacing.s) {
            if outcome == .thanks {
                TipIcon(productId: "tip_big")
                    .frame(width: 56, height: 56)
            }
            VStack(alignment: .leading, spacing: Spacing.xxs) {
                switch outcome {
                case .thanks:
                    Text(jar.thanksTitle).textRole(.heading)
                    Text(jar.thanksBody).textRole(.callout)
                case .pending:
                    Text(jar.pending).textRole(.callout)
                case .failed:
                    Text(jar.failed).textRole(.callout, color: Palette.critical)
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            Button("Close", action: dismiss)
                .font(.subheadline.weight(.medium))
        }
        .padding(Metrics.cardPadding)
        .surface(outcome == .failed ? .elevated : .card, radius: Metrics.tileRadius)
        .accessibilityElement(children: .combine)
        .onAppear {
            let text: String
            switch outcome {
            case .thanks: text = "\(jar.thanksTitle) \(jar.thanksBody)"
            case .pending: text = jar.pending
            case .failed: text = jar.failed
            }
            UIAccessibility.post(notification: .announcement, argument: text)
        }
    }
}

/// The Settings section that opens the Tip Jar.
struct TipJarSettingsSection: View {
    var body: some View {
        Section {
            NavigationLink(TipJar.shared.title) { TipJarView() }
        } header: {
            ListHeader(text: "Support PumpDash")
        } footer: {
            ListFooter(text: TipJar.shared.settingsFooter)
        }
        .clinicalRow()
    }
}
