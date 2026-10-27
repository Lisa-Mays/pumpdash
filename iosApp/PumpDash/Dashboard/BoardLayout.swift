import Foundation

/// The user's arrangement of the board at the top of Home: which values are
/// large tiles, which sit in the top bar above the glucose reading or the
/// bottom bar under the chart, and which are left off. Each place keeps its
/// own order. Without a pump the board shows only the glucose figures, and
/// this layout does not apply.
///
/// Saved on the phone as one short line, e.g.
/// "large:iob,battery,insulin;top:bolus,pumpData;bottom:site;hidden:basal",
/// and the default layout saves as "". Plain Swift, so the rules are checked
/// without a device.
struct BoardLayout: Equatable {

    /// Everything the board can show. The 24-hour average is not one: it is a
    /// detail card only, and an "average" in a saved layout is dropped like any
    /// unknown name.
    enum Item: String, CaseIterable, Hashable {
        case iob, bolus, battery, pumpData, insulin, site, sensor, carbs, timeInRange, basal, controlIq, lastUpload

        /// The name in Home layout.
        var title: String {
            switch self {
            case .iob: return "Insulin on board"
            case .bolus: return "Last bolus"
            case .battery: return "Pump charge"
            case .pumpData: return "Pump data age"
            case .insulin: return "Cartridge insulin"
            case .site: return "Site"
            case .sensor: return "Sensor"
            case .carbs: return "Carbs today"
            case .timeInRange: return "Time in range"
            case .basal: return "Basal rate"
            case .controlIq: return "Pump mode"
            case .lastUpload: return "Last upload"
            }
        }

        var symbol: String {
            switch self {
            case .iob: return "drop.circle"
            case .bolus: return "syringe"
            case .battery: return "battery.75percent"
            case .pumpData: return "clock.arrow.circlepath"
            case .insulin: return "cross.vial"
            case .site: return "bandage"
            case .sensor: return "sensor.tag.radiowaves.forward"
            case .carbs: return "fork.knife"
            case .timeInRange: return "target"
            case .basal: return "chart.line.flattrend.xyaxis"
            case .controlIq: return "point.3.filled.connected.trianglepath.dotted"
            case .lastUpload: return "icloud.and.arrow.up"
            }
        }
    }

    /// Where an item goes. Raw values are saved; keep them stable.
    enum Place: String, CaseIterable, Hashable {
        case large, top, bottom, hidden

        /// The section heading in Home layout.
        var title: String {
            switch self {
            case .large: return "Large tiles"
            case .top: return "Top bar"
            case .bottom: return "Bottom bar"
            case .hidden: return "Hidden from Home"
            }
        }

        /// The choice in an item's menu.
        var choice: String {
            switch self {
            case .large: return "Large tile"
            case .top: return "Top bar"
            case .bottom: return "Bottom bar"
            case .hidden: return "Hidden"
            }
        }
    }

    /// The UserDefaults key the layout is saved under.
    static let storageKey = "boardLayout"

    /// Insulin on board, pump charge and cartridge insulin large; the pump's mode in the bottom bar where carbs were.
    static let standard = BoardLayout(lists: [
        .large: [.iob, .battery, .insulin],
        .top: [.bolus, .pumpData],
        .bottom: [.site, .sensor, .controlIq],
        .hidden: [.carbs, .timeInRange, .basal, .lastUpload],
    ])

    /// Every item exactly once, across the four places.
    private(set) var lists: [Place: [Item]]

    init(lists: [Place: [Item]]) {
        self.lists = Self.complete(lists)
    }

    /// Reads a saved layout. Empty or unreadable text gives the default.
    /// Unknown names are dropped, a repeated item keeps its first place, and an
    /// item the text doesn't mention (one added in a later version) goes to the
    /// end of its default place.
    init(stored: String) {
        guard !stored.isEmpty else {
            self = .standard
            return
        }
        var lists: [Place: [Item]] = [:]
        var seen: Set<Item> = []
        for part in stored.split(separator: ";") {
            let pieces = part.split(separator: ":", maxSplits: 1)
            guard let first = pieces.first,
                  let place = Place(rawValue: first.trimmingCharacters(in: .whitespaces)) else { continue }
            let names = pieces.count > 1 ? pieces[1].split(separator: ",") : []
            for name in names {
                guard let item = Item(rawValue: name.trimmingCharacters(in: .whitespaces)), !seen.contains(item) else { continue }
                seen.insert(item)
                lists[place, default: []].append(item)
            }
        }
        self.init(lists: lists)
    }

    /// The text to save. The default layout saves as "", so a later version's
    /// default applies in full to anyone who never changed it.
    var stored: String {
        guard !isStandard else { return "" }
        return Place.allCases
            .map { "\($0.rawValue):" + items(in: $0).map(\.rawValue).joined(separator: ",") }
            .joined(separator: ";")
    }

    var isStandard: Bool { self == Self.standard }

    func items(in place: Place) -> [Item] { lists[place] ?? [] }

    func place(of item: Item) -> Place {
        Place.allCases.first { items(in: $0).contains(item) } ?? .hidden
    }

    // MARK: changes

    /// Moves an item to the end of another place. Its own place leaves it where it is.
    mutating func move(_ item: Item, to place: Place) {
        guard self.place(of: item) != place else { return }
        for p in Place.allCases { lists[p]?.removeAll { $0 == item } }
        lists[place, default: []].append(item)
    }

    /// A list drag within one place: the same offsets SwiftUI's onMove passes
    /// (destination counted before the moved rows are taken out).
    mutating func move(in place: Place, fromOffsets source: IndexSet, toOffset destination: Int) {
        var list = items(in: place)
        let picked = source.filter { list.indices.contains($0) }
        guard !picked.isEmpty else { return }
        let moving = picked.map { list[$0] }
        for index in picked.reversed() { list.remove(at: index) }
        let target = min(max(destination - picked.filter { $0 < destination }.count, 0), list.count)
        list.insert(contentsOf: moving, at: target)
        lists[place] = list
    }

    /// A drag within a place: puts an item at position `to` in its own place (0 is first; the count or more is last).
    mutating func moveWithin(_ item: Item, to: Int) {
        let p = place(of: item)
        var list = items(in: p).filter { $0 != item }
        list.insert(item, at: min(max(to, 0), list.count))
        lists[p] = list
    }

    /// What a place offers to add: the items not on Home, in their order.
    var addable: [Item] { items(in: .hidden) }

    // MARK: rules

    /// Every item once: keeps the given places and order, and puts any missing
    /// item at the end of its default place.
    private static func complete(_ given: [Place: [Item]]) -> [Place: [Item]] {
        var lists: [Place: [Item]] = [:]
        var seen: Set<Item> = []
        for place in Place.allCases {
            lists[place] = (given[place] ?? []).filter { seen.insert($0).inserted }
        }
        for item in Item.allCases where !seen.contains(item) {
            lists[defaultPlace(of: item), default: []].append(item)
        }
        return lists
    }

    /// Where an item sits in the default layout. Spelled out rather than read
    /// from [standard], which is built through [complete].
    private static func defaultPlace(of item: Item) -> Place {
        switch item {
        case .iob, .battery, .insulin: return .large
        case .bolus, .pumpData: return .top
        case .site, .sensor, .controlIq: return .bottom
        case .carbs, .timeInRange, .basal, .lastUpload: return .hidden
        }
    }
}
