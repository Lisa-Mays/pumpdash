package com.pumpdash.core.presentation

import com.pumpdash.core.presentation.DashboardContent.CardID

/**
 * The user's arrangement of the detail cards below the board: their order and
 * which ones are hidden. The board never hides a value; hiding a card only
 * takes its long form off Home. A hidden card with an item on the board still
 * opens from it; any hidden card comes back from Dashboard cards.
 *
 * Saved on the phone as one short line, e.g. "glucose,-average,iob,...",
 * where a leading minus marks a hidden card. The default layout saves as "".
 * The same line the iPhone app saves.
 */
class CardLayout private constructor(order: List<CardID>, hidden: Set<CardID>) {

    /** Every card exactly once, in the user's order. */
    val order: List<CardID> = complete(order)
    val hidden: Set<CardID> = hidden

    /** The text to save. The default layout saves as "", so a later version's default applies to anyone who never changed it. */
    val stored: String
        get() = if (isStandard) "" else order.joinToString(",") { if (it in hidden) "-${it.raw}" else it.raw }

    val isStandard: Boolean get() = order == CardID.entries.toList() && hidden.isEmpty()

    fun isHidden(id: CardID): Boolean = id in hidden

    /**
     * The cards to draw, in the user's order: those present now and not
     * hidden. A pinned card (one nothing on the board opens right now) is
     * drawn even when hidden, so no card is ever out of reach.
     */
    fun shown(present: List<CardID>, pinned: Set<CardID> = emptySet()): List<CardID> =
        order.filter { it in present && (it !in hidden || it in pinned) }

    /** Present cards the user has hidden and Home leaves out, in the user's order. */
    fun hiddenCards(present: List<CardID>, pinned: Set<CardID> = emptySet()): List<CardID> =
        order.filter { it in present && it in hidden && it !in pinned }

    fun withHidden(id: CardID, isHidden: Boolean): CardLayout =
        CardLayout(order, if (isHidden) hidden + id else hidden - id)

    /** Whether Move up (-1) or Move down (+1) can apply to a card on Home. */
    fun canMove(id: CardID, step: Int, present: List<CardID>, pinned: Set<CardID> = emptySet()): Boolean {
        val shown = shown(present, pinned)
        val at = shown.indexOf(id)
        return at >= 0 && (at + step) in shown.indices
    }

    /** Moves a card past the next shown card above (-1) or below (+1) it on Home. Hidden cards keep their places. */
    fun movingShown(id: CardID, step: Int, present: List<CardID>, pinned: Set<CardID> = emptySet()): CardLayout {
        if (step == 0 || !canMove(id, step, present, pinned)) return this
        val shown = shown(present, pinned)
        val neighbour = shown[shown.indexOf(id) + (if (step < 0) -1 else 1)]
        val next = order.filter { it != id }.toMutableList()
        val at = next.indexOf(neighbour)
        next.add(if (step < 0) at else at + 1, id)
        return CardLayout(next, hidden)
    }

    /**
     * A drag on Home: puts a card at position [to] among the shown cards (0 is
     * first; the count of shown cards or more is last). Hidden cards keep their
     * places between the shown ones.
     */
    fun movingShownTo(id: CardID, to: Int, present: List<CardID>, pinned: Set<CardID> = emptySet()): CardLayout {
        val shown = shown(present, pinned)
        if (id !in shown) return this
        val others = shown.filter { it != id }
        val next = order.filter { it != id }.toMutableList()
        val at = when {
            others.isEmpty() -> next.size
            to <= 0 -> next.indexOf(others.first())
            to >= others.size -> next.indexOf(others.last()) + 1
            else -> next.indexOf(others[to])
        }
        next.add(at, id)
        return CardLayout(next, hidden)
    }

    /** Moves a card one place up (-1) or down (+1) in the full list, as the editor's arrows do. */
    fun moving(id: CardID, step: Int): CardLayout {
        val from = order.indexOf(id)
        val to = from + step
        if (from < 0 || to !in order.indices) return this
        val next = order.toMutableList()
        next.removeAt(from)
        next.add(to, id)
        return CardLayout(next, hidden)
    }

    override fun equals(other: Any?): Boolean = other is CardLayout && other.order == order && other.hidden == hidden
    override fun hashCode(): Int = order.hashCode() * 31 + hidden.hashCode()

    companion object {
        /** The key the layout is saved under. */
        const val STORAGE_KEY = "dashboardCards"

        /** Every card, in the order the design puts them. */
        val standard = CardLayout(CardID.entries.toList(), emptySet())

        /**
         * Reads a saved layout. Empty or unreadable text gives the default.
         * Unknown names are dropped, a repeated name keeps its first place, and
         * a card the text doesn't mention (one added in a later version) goes
         * back beside the card it follows by default, shown.
         */
        fun parse(stored: String): CardLayout {
            val order = mutableListOf<CardID>()
            val hidden = mutableSetOf<CardID>()
            for (token in stored.split(",")) {
                val name = token.trim()
                val isHidden = name.startsWith("-")
                val id = CardID.of(if (isHidden) name.drop(1) else name) ?: continue
                if (id in order) continue
                order += id
                if (isHidden) hidden += id
            }
            return CardLayout(order, hidden)
        }

        /** Every card once: keeps the given order and puts any missing card right after the card it follows by default. */
        private fun complete(given: List<CardID>): List<CardID> {
            val order = mutableListOf<CardID>()
            for (id in given) if (id !in order) order += id
            val all = CardID.entries
            all.forEachIndexed { n, id ->
                if (id in order) return@forEachIndexed
                if (n == 0) {
                    order.add(0, id)
                } else {
                    val previous = order.indexOf(all[n - 1])
                    if (previous >= 0) order.add(previous + 1, id) else order += id
                }
            }
            return order
        }
    }
}

/**
 * The user's arrangement of the board at the top of Home: which values are
 * large tiles, which sit in the top bar above the glucose reading or the
 * bottom bar under the chart, and which are left off. Each place keeps its
 * own order. Without a pump the board shows only the glucose figures, and
 * this layout does not apply.
 *
 * Saved as one short line, e.g.
 * "large:iob,battery,insulin;top:bolus,pumpData;bottom:site;hidden:basal",
 * and the default layout saves as "". The same line the iPhone app saves.
 */
class BoardLayout private constructor(given: Map<Place, List<Item>>) {

    /**
     * Everything the board can show. [raw] is saved; keep it stable. The
     * 24-hour average is not one: it is a detail card only, and an "average"
     * in a saved layout is dropped like any unknown name.
     */
    enum class Item(val raw: String, val title: String, val symbol: String) {
        Iob("iob", "Insulin on board", "drop.circle"),
        Bolus("bolus", "Last bolus", "syringe"),
        Battery("battery", "Pump charge", "battery.75percent"),
        PumpData("pumpData", "Pump data age", "clock.arrow.circlepath"),
        Insulin("insulin", "Cartridge insulin", "cross.vial"),
        Site("site", "Site", "bandage"),
        Sensor("sensor", "Sensor", "sensor.tag.radiowaves.forward"),
        Carbs("carbs", "Carbs today", "fork.knife"),
        TimeInRange("timeInRange", "Time in range", "target"),
        Basal("basal", "Basal rate", "chart.line.flattrend.xyaxis"),
        /** Sleep, Exercise, or whether Control-IQ is on. */
        ControlIq("controlIq", "Pump mode", "point.3.filled.connected.trianglepath.dotted"),
        LastUpload("lastUpload", "Last upload", "icloud.and.arrow.up");

        companion object {
            fun of(raw: String): Item? = entries.firstOrNull { it.raw == raw }
        }
    }

    /** Where an item goes. [raw] is saved; keep it stable. */
    enum class Place(val raw: String, val title: String, val choice: String, val footer: String) {
        Large("large", "Large tiles", "Large tile", "Shown big at the top of Home, up to three to a row."),
        Top("top", "Top bar", "Top bar", "Small items above the glucose reading."),
        Bottom("bottom", "Bottom bar", "Bottom bar", "Small items under the chart."),
        Hidden("hidden", "Hidden from Home", "Hidden", "Left off the board; their cards are set in Detail cards below.");

        companion object {
            fun of(raw: String): Place? = entries.firstOrNull { it.raw == raw }
        }
    }

    /** Every item exactly once, across the four places. */
    private val lists: Map<Place, List<Item>> = complete(given)

    val stored: String
        get() = if (isStandard) "" else Place.entries.joinToString(";") { p -> "${p.raw}:" + items(p).joinToString(",") { it.raw } }

    val isStandard: Boolean get() = this == standard

    fun items(place: Place): List<Item> = lists[place] ?: emptyList()

    fun place(item: Item): Place = Place.entries.firstOrNull { item in items(it) } ?: Place.Hidden

    /** Moves an item to the end of another place. Its own place leaves it where it is. */
    fun moving(item: Item, to: Place): BoardLayout {
        if (place(item) == to) return this
        val next = Place.entries.associateWith { p -> items(p).filter { it != item } }.toMutableMap()
        next[to] = next.getValue(to) + item
        return BoardLayout(next)
    }

    /** Moves an item one place up (-1) or down (+1) within its own place, as the editor's arrows do. */
    fun movingWithin(item: Item, step: Int): BoardLayout {
        val p = place(item)
        val list = items(p).toMutableList()
        val from = list.indexOf(item)
        val to = from + step
        if (from < 0 || to !in list.indices) return this
        list.removeAt(from)
        list.add(to, item)
        return BoardLayout(lists + (p to list))
    }

    /** A drag within a place: puts an item at position [to] in its own place (0 is first; the count or more is last). */
    fun movingWithinTo(item: Item, to: Int): BoardLayout {
        val p = place(item)
        val list = items(p).filter { it != item }.toMutableList()
        list.add(to.coerceIn(0, list.size), item)
        return BoardLayout(lists + (p to list))
    }

    /** What a place offers to add: the items not on Home, in their order. */
    fun addable(): List<Item> = items(Place.Hidden)

    override fun equals(other: Any?): Boolean = other is BoardLayout && Place.entries.all { other.items(it) == items(it) }
    override fun hashCode(): Int = Place.entries.map { items(it) }.hashCode()

    companion object {
        /** The key the layout is saved under. */
        const val STORAGE_KEY = "boardLayout"

        /** Insulin on board, pump charge and cartridge insulin large; the pump's mode in the bottom bar where carbs were. */
        val standard = BoardLayout(
            mapOf(
                Place.Large to listOf(Item.Iob, Item.Battery, Item.Insulin),
                Place.Top to listOf(Item.Bolus, Item.PumpData),
                Place.Bottom to listOf(Item.Site, Item.Sensor, Item.ControlIq),
                Place.Hidden to listOf(Item.Carbs, Item.TimeInRange, Item.Basal, Item.LastUpload),
            ),
        )

        /**
         * Reads a saved layout. Empty or unreadable text gives the default.
         * Unknown names are dropped, a repeated item keeps its first place,
         * and an item the text doesn't mention goes to the end of its default place.
         */
        fun parse(stored: String): BoardLayout {
            if (stored.isEmpty()) return standard
            val lists = mutableMapOf<Place, MutableList<Item>>()
            val seen = mutableSetOf<Item>()
            for (part in stored.split(";")) {
                val pieces = part.split(":", limit = 2)
                val place = Place.of(pieces[0].trim()) ?: continue
                val names = if (pieces.size > 1) pieces[1].split(",").filter { it.isNotEmpty() } else emptyList()
                for (name in names) {
                    val item = Item.of(name.trim()) ?: continue
                    if (!seen.add(item)) continue
                    lists.getOrPut(place) { mutableListOf() } += item
                }
            }
            return BoardLayout(lists)
        }

        /** Every item once: keeps the given places and order, and puts any missing item at the end of its default place. */
        private fun complete(given: Map<Place, List<Item>>): Map<Place, List<Item>> {
            val lists = mutableMapOf<Place, MutableList<Item>>()
            val seen = mutableSetOf<Item>()
            for (place in Place.entries) {
                lists[place] = (given[place] ?: emptyList()).filter { seen.add(it) }.toMutableList()
            }
            for (item in Item.entries) if (item !in seen) lists.getValue(defaultPlace(item)) += item
            return lists
        }

        private fun defaultPlace(item: Item): Place = when (item) {
            Item.Iob, Item.Battery, Item.Insulin -> Place.Large
            Item.Bolus, Item.PumpData -> Place.Top
            Item.Site, Item.Sensor, Item.ControlIq -> Place.Bottom
            Item.Carbs, Item.TimeInRange, Item.Basal, Item.LastUpload -> Place.Hidden
        }
    }
}
