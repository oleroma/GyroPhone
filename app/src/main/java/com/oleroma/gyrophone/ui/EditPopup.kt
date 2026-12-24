package com.oleroma.gyrophone.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One line of [ControlPopup]. */
internal class PopupItem(val icon: ImageVector, val label: String, val danger: Boolean = false, val onClick: () -> Unit)

/** A control's long-press popup in edit mode: [items] in two columns, so all of them fit beside it in landscape. */
@Composable
internal fun ControlPopup(items: List<PopupItem>) {
    val shape = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp)
    Column(
        Modifier.clip(shape).background(HUD_PANEL).border(1.dp, HUD_ACCENT.copy(alpha = 0.45f), shape).padding(4.dp),
    ) {
        for (pair in items.chunked(2)) Row {
            for (item in pair) {
                val ink = if (item.danger) Color(0xFFFF8A80) else HUD_TEXT
                Row(
                    Modifier.clickable(onClick = item.onClick).width(152.dp).height(44.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(item.icon, contentDescription = null, tint = if (item.danger) ink else HUD_ACCENT, modifier = Modifier.size(18.dp))
                    Text(item.label, style = TextStyle(ink, 13.sp), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
