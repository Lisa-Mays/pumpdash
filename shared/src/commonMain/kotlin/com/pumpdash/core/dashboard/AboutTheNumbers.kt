package com.pumpdash.core.dashboard

/** One titled paragraph of the "About the numbers" page. */
data class InfoSection(val title: String, val body: String)

/**
 * Where each number on screen comes from and how it is worked out, shown in
 * Settings > About the numbers on both apps. One copy here, so iOS and
 * Android never explain the same value two ways. Keep it in step with the
 * code it describes (PumpEstimator, Trend, GlucoseMath, Freshness, UploadMode).
 */
object AboutTheNumbers {
    val sections: List<InfoSection> = listOf(
        InfoSection(
            "Where the data comes from",
            "Everything PumpDash shows comes from your Tandem Source account: the pump's own log of " +
                "insulin delivery, its settings and status, and the CGM readings the pump receives. " +
                "PumpDash reads it with your own Tandem sign-in and never sends anything to your pump.",
        ),
        InfoSection(
            "How current it is",
            "The pump sends its log to Tandem Source about once an hour, or about every 5 minutes once " +
                "Sugarmate is linked to your Tandem Source account. PumpDash learns which from the " +
                "uploads it sees (within about an hour with the app open, or after a couple of visits) " +
                "and checks Tandem to match. Every value is as old as the pump's last upload, " +
                "and each screen says when that was. After more than two missed uploads in a row the " +
                "app shows \"Disconnected - Stale Data\" in red.",
        ),
        InfoSection(
            "Glucose and trend arrow",
            "Glucose readings are the CGM values recorded by the pump. The trend arrow is worked out by " +
                "PumpDash from the last 15 minutes of readings, using the standard CGM rates of 1, 2 " +
                "and 3 mg/dL per minute, so it can differ from the arrow in the CGM app.",
        ),
        InfoSection(
            "Insulin on board",
            "While the pump's latest report is 10 minutes old or less, IOB is the pump's own number. " +
                "Once it is older, PumpDash estimates it forward to now with a standard exponential " +
                "insulin curve (5-hour action time, peak at 75 minutes) and marks it Est. It is not " +
                "shown once the pump's data is more than 6 hours old.",
        ),
        InfoSection(
            "Insulin remaining",
            "PumpDash cannot read the cartridge. Insulin remaining is calculated from the last cartridge " +
                "fill minus the insulin the pump has logged since, and is marked Est. when it is also " +
                "projected forward at the current basal rate.",
        ),
        InfoSection(
            "Time in range and average",
            "Both use the last 24 hours of readings and the high and low limits from the pump's " +
                "settings (70 to 180 mg/dL when none are set). They are shown only when at least 3 " +
                "hours of readings are available.",
        ),
        InfoSection(
            "Not a medical device",
            "PumpDash has not been reviewed or approved by the FDA or by Tandem Diabetes Care. Values " +
                "can be delayed, missing or estimated. Never use it to decide on insulin doses or " +
                "treatment; check the pump or CGM itself and follow your healthcare team's advice.",
        ),
    )
}
