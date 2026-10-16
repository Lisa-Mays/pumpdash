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
            "The pump data comes from your Tandem Source account: the pump's own log of insulin " +
                "delivery, its settings and status, and the CGM readings the pump receives. PumpDash " +
                "reads it with your own Tandem sign-in and never sends anything to your pump. If you " +
                "connect Dexcom Share (optional), glucose comes from Dexcom instead, with the pump's " +
                "readings as the backup.",
        ),
        InfoSection(
            "How current it is",
            "The pump sends its log to Tandem Source about once an hour, or around every 5 minutes once " +
                "Sugarmate is linked to your Tandem Source account. PumpDash expects Sugarmate to be " +
                "linked and checks Tandem around every 5 minutes while it is open. Every value is as old " +
                "as the pump's last upload, and each screen says when that was. Once the pump data on " +
                "screen is more than 15 minutes old, the top of Home says how old it is, in red " +
                "(\"Pump data 20 minutes ago\").",
        ),
        InfoSection(
            "Glucose and trend arrow",
            "With Dexcom Share connected, glucose readings reach PumpDash within about a minute of the " +
                "sensor. Without it, they are the CGM values recorded by the pump, which arrive with each " +
                "pump upload and can be about 10 minutes old. The trend arrow is worked out by " +
                "PumpDash from the last 15 minutes of readings, using the standard CGM rates of 1, 2 " +
                "and 3 mg/dL per minute, so it can differ from the arrow in the CGM app.",
        ),
        InfoSection(
            "Insulin on board",
            "IOB is always the pump's own number, exactly as it last reported it. PumpDash never " +
                "estimates or adjusts it. Its colour says how old that report is: green up to 10 " +
                "minutes, yellow after 10, red after 15. An old IOB does not include insulin " +
                "delivered since, and some of it has already been used. The pump reports IOB every 10 " +
                "minutes while it is above 0, but only hourly at 0, and reports again as soon as it " +
                "rises; so an IOB of 0 with no bolus since counts as current while the pump data is.",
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
