import Foundation

/// The user's arrangement of the detail cards below the bars: their order and
/// which ones are hidden. The bars never move or hide, so their values stay on
/// screen; hiding a card only takes its long form off Home. A hidden card with
/// an item in the bars still opens from it; any hidden card comes back from
/// the Dashboard cards screen.
///
/// Saved on the phone as one short line, e.g. "glucose,-average,iob,...", where
/// a leading minus marks a hidden card. The default layout saves as "".
/// Plain Swift, so the rules are checked without a device.
struct CardLayout: Equatable {
    typealias ID = DashboardContent.CardID

    /// The UserDefaults key the layout is saved under.
    static let storageKey = "dashboardCards"

    /// Every card, in the order the shared design puts them.
    static let standard = CardLayout(order: ID.allCases, hidden: [])

    /// Every card exactly once, in the user's order.
    private(set) var order: [ID]
    private(set) var hidden: Set<ID>

    init(order: [ID], hidden: Set<ID>) {
        self.order = Self.complete(order)
        self.hidden = hidden
    }

    /// Reads a saved layout. Empty or unreadable text gives the default.
    /// Unknown names are dropped, a repeated name keeps its first place, and a
    /// card the text doesn't mention (one added in a later version) goes back
    /// beside the card it follows by default, shown.
    init(stored: String) {
        var order: [ID] = []
        var hidden: Set<ID> = []
        for token in stored.split(separator: ",") {
            let name = token.trimmingCharacters(in: .whitespaces)
            let isHidden = name.hasPrefix("-")
            guard let id = ID(rawValue: isHidden ? String(name.dropFirst()) : name), !order.contains(id) else { continue }
            order.append(id)
            if isHidden { hidden.insert(id) }
        }
        self.init(order: order, hidden: hidden)
    }

    /// The text to save. The default layout saves as "", so a later version's
    /// default order applies in full to anyone who never changed it.
    var stored: String {
        guard !isStandard else { return "" }
        return order.map { hidden.contains($0) ? "-\($0.rawValue)" : $0.rawValue }.joined(separator: ",")
    }

    var isStandard: Bool { self == Self.standard }

    func isHidden(_ id: ID) -> Bool { hidden.contains(id) }

    /// The cards to draw, in the user's order: those present now and not hidden.
    /// A pinned card (one nothing in the overview opens right now) is drawn
    /// even when hidden, so no card is ever out of reach.
    func shown(among present: [ID], pinned: Set<ID> = []) -> [ID] {
        order.filter { present.contains($0) && (!hidden.contains($0) || pinned.contains($0)) }
    }

    /// Present cards the user has hidden and Home leaves out, in the user's order.
    func hiddenCards(among present: [ID], pinned: Set<ID> = []) -> [ID] {
        order.filter { present.contains($0) && hidden.contains($0) && !pinned.contains($0) }
    }

    // MARK: changes

    mutating func setHidden(_ id: ID, _ isHidden: Bool) {
        if isHidden { hidden.insert(id) } else { hidden.remove(id) }
    }

    /// A list drag: the same offsets SwiftUI's onMove passes (destination
    /// counted before the moved rows are taken out).
    mutating func move(fromOffsets source: IndexSet, toOffset destination: Int) {
        let picked = source.filter { order.indices.contains($0) }
        guard !picked.isEmpty else { return }
        let moving = picked.map { order[$0] }
        var rest = order
        for index in picked.reversed() { rest.remove(at: index) }
        let target = min(max(destination - picked.filter { $0 < destination }.count, 0), rest.count)
        rest.insert(contentsOf: moving, at: target)
        order = rest
    }

    /// Whether Move up (-1) or Move down (+1) can apply to a card on Home.
    func canMove(_ id: ID, by step: Int, among present: [ID], pinned: Set<ID> = []) -> Bool {
        let shown = shown(among: present, pinned: pinned)
        guard let at = shown.firstIndex(of: id) else { return false }
        return shown.indices.contains(at + step)
    }

    /// Moves a card past the next shown card above (-1) or below (+1) it on
    /// Home. Hidden cards and cards without a pump keep their places.
    mutating func moveShown(_ id: ID, by step: Int, among present: [ID], pinned: Set<ID> = []) {
        guard step != 0, canMove(id, by: step, among: present, pinned: pinned) else { return }
        let shown = shown(among: present, pinned: pinned)
        let neighbour = shown[shown.firstIndex(of: id)! + (step < 0 ? -1 : 1)]
        order.removeAll { $0 == id }
        let at = order.firstIndex(of: neighbour)!
        order.insert(id, at: step < 0 ? at : at + 1)
    }

    /// A drag on Home: puts a card at position `to` among the shown cards (0 is
    /// first; the count of shown cards or more is last). Hidden cards keep their
    /// places between the shown ones.
    mutating func moveShown(_ id: ID, to: Int, among present: [ID], pinned: Set<ID> = []) {
        let shown = shown(among: present, pinned: pinned)
        guard shown.contains(id) else { return }
        let others = shown.filter { $0 != id }
        var next = order.filter { $0 != id }
        let at: Int
        if others.isEmpty {
            at = next.count
        } else if to <= 0 {
            at = next.firstIndex(of: others[0])!
        } else if to >= others.count {
            at = next.firstIndex(of: others[others.count - 1])! + 1
        } else {
            at = next.firstIndex(of: others[to])!
        }
        next.insert(id, at: at)
        order = next
    }

    // MARK: rules

    /// Every card once: keeps the given order and puts any missing card right
    /// after the card it follows in the default order.
    private static func complete(_ given: [ID]) -> [ID] {
        var order: [ID] = []
        for id in given where !order.contains(id) { order.append(id) }
        let all = ID.allCases
        for (n, id) in all.enumerated() where !order.contains(id) {
            // Every card before this one in the default order is already placed.
            if n == 0 {
                order.insert(id, at: 0)
            } else if let previous = order.firstIndex(of: all[n - 1]) {
                order.insert(id, at: previous + 1)
            } else {
                order.append(id)
            }
        }
        return order
    }
}
