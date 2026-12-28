package com.kachat.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.vector.ImageVector
import com.kachat.app.ui.theme.IosSymbols

/**
 * The outlined symbol iPhone's menus draw where a Material one is named: a pencil, a bin, two sheets. One place for every
 * panel, so a new item gets iPhone's drawing without naming it. Any other icon is drawn as given.
 */
internal fun iosMenuSymbol(icon: ImageVector): ImageVector = when (icon.name.substringAfterLast('.')) {
    "Delete", "DeleteOutline" -> IosSymbols.Trash
    "Edit" -> IosSymbols.Pencil
    "ContentCopy" -> IosSymbols.DocOnDoc
    "SwapHoriz" -> IosSymbols.ArrowLeftArrowRight
    "FileUpload", "IosShare", "Share" -> IosSymbols.SquareAndArrowUp
    "FileDownload", "Download" -> IosSymbols.SquareAndArrowDown
    "VisibilityOff" -> IosSymbols.EyeSlash
    "Visibility" -> IosSymbols.Eye
    "CheckCircle" -> IosSymbols.CheckmarkCircle
    "PieChart" -> IosSymbols.ChartPie
    "VerifiedUser" -> IosSymbols.CheckmarkShield
    "Person" -> IosSymbols.PersonCropCircle
    "Groups" -> IosSymbols.Person3
    "Public" -> IosSymbols.Globe
    "Key" -> IosSymbols.Key
    "Notifications" -> Icons.Outlined.Notifications
    "NotificationsOff" -> Icons.Outlined.NotificationsOff
    "Settings" -> Icons.Outlined.Settings
    "Folder" -> Icons.Outlined.Folder
    "PanTool" -> Icons.Outlined.PanTool
    "CreditCard" -> Icons.Outlined.CreditCard
    "Schedule" -> Icons.Outlined.Schedule
    "Image" -> Icons.Outlined.Image
    "PersonAdd" -> Icons.Outlined.PersonAdd
    "PersonRemove" -> Icons.Outlined.PersonRemove
    "Payments" -> Icons.Outlined.Payments
    "PushPin" -> Icons.Outlined.PushPin
    "Chat" -> IosSymbols.BubbleLeftAndBubbleRight
    else -> icon
}
