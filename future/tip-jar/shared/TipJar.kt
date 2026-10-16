package com.pumpdash.core.tips

/**
 * One tip in Settings > Tip Jar.
 *
 * [productId] must match the product in App Store Connect (type Consumable)
 * and in Play Console (a one-time product the app consumes) exactly.
 * [usPriceCents] is the price set there for the United States. The apps never
 * show it: they show the store's own price for the user's country and
 * currency. It is here so the catalog and its test state the intended price
 * points and the cap.
 */
data class TipOption(
    val productId: String,
    val title: String,
    val usPriceCents: Int,
)

/**
 * The tip jar: an optional way to support PumpDash. Each tip is a consumable
 * in-app purchase that unlocks nothing. App Store Review Guideline 3.1.1
 * allows tipping the developer through in-app purchase, and Google Play
 * bills it as a one-time product. It is a tip, never a "donation": that word
 * means a charity to both stores.
 *
 * One copy of the products and the wording, so iPhone and Android offer the
 * same tips and say the same thing.
 */
object TipJar {
    /** Smallest first, the order both apps show them in. */
    val options: List<TipOption> = listOf(
        TipOption("tip_small", "Small coffee", 99),
        TipOption("tip_coffee", "Coffee", 299),
        // The cap is $4.99: no tip should be large while PumpDash depends on Tandem Source.
        TipOption("tip_lunch", "Lunch", 499),
    )

    val productIds: List<String> = options.map { it.productId }

    /**
     * The largest tip, in US cents. No bigger product exists in either
     * store, so no single purchase can go above it.
     */
    val capUsCents: Int = options.maxOf { it.usPriceCents }

    fun option(productId: String): TipOption? = options.firstOrNull { it.productId == productId }

    val title = "Tip Jar"

    /** Under the Settings row that opens the jar. */
    val settingsFooter = "Optional tips that support PumpDash's development. They don't unlock anything."

    val intro = "PumpDash is free because I believe families managing type 1 diabetes should have " +
        "easy access to the information they need.\n\n" +
        "If you've found the app helpful, you can leave a small tip to support ongoing development. " +
        "It's completely optional, and every feature will always be available without tipping."

    val thanksTitle = "Thank you!"
    val thanksBody = "Your tip means a lot. It helps keep PumpDash going for every family that uses it."

    /** Ask to Buy, or a payment method that settles later. */
    val pending = "Your tip is waiting for approval. It will go through on its own once it's approved."

    val failed = "That tip didn't go through. Please try again later."

    val unavailable = "Tips aren't available right now. Check your connection and try again."

    val retry = "Try again"
}
