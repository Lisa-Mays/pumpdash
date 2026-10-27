package com.pumpdash.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SouthEast
import androidx.compose.material.icons.filled.TheaterComedy
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.AddLink
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Battery5Bar
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Vaccines
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * The shared content names its symbols by the iPhone app's SF Symbol names,
 * so both apps show the same thing; this maps each to its Material icon.
 */
object Symbols {
    fun of(name: String): ImageVector = when (name) {
        "drop.fill" -> Icons.Filled.WaterDrop
        "drop.circle" -> Icons.Outlined.WaterDrop
        "target" -> Icons.Outlined.TrackChanges
        "chart.bar.xaxis" -> Icons.Outlined.BarChart
        "fork.knife" -> Icons.Outlined.Restaurant
        "cross.vial" -> Icons.Outlined.Medication
        "syringe" -> Icons.Outlined.Vaccines
        "list.bullet.rectangle" -> Icons.AutoMirrored.Outlined.ListAlt
        "battery.75percent" -> Icons.Outlined.Battery5Bar
        "battery.100percent.bolt" -> Icons.Outlined.BatteryChargingFull
        "sensor.tag.radiowaves.forward" -> Icons.Outlined.Sensors
        "bandage" -> Icons.Outlined.Healing
        "arrow.triangle.2.circlepath" -> Icons.Outlined.Sync
        "clock.arrow.circlepath" -> Icons.Outlined.History
        "chart.line.flattrend.xyaxis" -> Icons.AutoMirrored.Outlined.ShowChart
        "chart.xyaxis.line" -> Icons.AutoMirrored.Outlined.ShowChart
        "point.3.filled.connected.trianglepath.dotted" -> Icons.Outlined.Hub
        "icloud.and.arrow.up" -> Icons.Outlined.CloudUpload
        "timer" -> Icons.Outlined.Timer
        "arrow.clockwise" -> Icons.Outlined.Refresh
        "calendar.badge.clock" -> Icons.Outlined.EventRepeat
        "wand.and.stars" -> Icons.Outlined.AutoFixHigh
        "pause.circle" -> Icons.Outlined.PauseCircle
        "clock" -> Icons.Outlined.Schedule
        "clock.badge.exclamationmark" -> Icons.Outlined.HourglassBottom
        "exclamationmark.triangle.fill" -> Icons.Filled.Warning
        "exclamationmark.triangle" -> Icons.Outlined.Warning
        "exclamationmark.circle.fill" -> Icons.Filled.Error
        "checkmark.circle.fill" -> Icons.Filled.CheckCircle
        "minus.circle" -> Icons.Outlined.RemoveCircleOutline
        "minus" -> Icons.Filled.Remove
        "plus" -> Icons.Filled.Add
        "line.3.horizontal" -> Icons.Filled.DragHandle
        "theatermasks.fill" -> Icons.Filled.TheaterComedy
        "gearshape" -> Icons.Outlined.Settings
        "house" -> Icons.Outlined.Home
        "chevron.down" -> Icons.Filled.KeyboardArrowDown
        "chevron.right" -> Icons.AutoMirrored.Filled.KeyboardArrowRight
        "chevron.left" -> Icons.AutoMirrored.Filled.KeyboardArrowLeft
        "eye.slash" -> Icons.Outlined.VisibilityOff
        "slider.horizontal.3" -> Icons.Outlined.Tune
        "info.circle" -> Icons.Outlined.Info
        "link.badge.plus" -> Icons.Outlined.AddLink
        "tray" -> Icons.Outlined.Inbox
        "person.crop.circle.badge.exclamationmark" -> Icons.Outlined.AccountCircle
        "arrow.up" -> Icons.Filled.ArrowUpward
        "arrow.down" -> Icons.Filled.ArrowDownward
        "arrow.right" -> Icons.AutoMirrored.Filled.ArrowForward
        "arrow.left" -> Icons.AutoMirrored.Filled.ArrowBack
        "arrow.up.right" -> Icons.Filled.NorthEast
        "arrow.down.right" -> Icons.Filled.SouthEast
        else -> Icons.Outlined.Circle
    }
}
