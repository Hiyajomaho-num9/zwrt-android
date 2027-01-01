package com.zwrt.mobile.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class ZwrtPalette(
    val isDark: Boolean,
    val bg: Color,
    val card: Color,
    val cardAlt: Color,
    val mutedBg: Color,
    val text: Color,
    val sub: Color,
    val border: Color,
    val brand: Color,
    val brandDark: Color,
    val ok: Color,
    val okBg: Color,
    val warn: Color,
    val warnBg: Color,
    val err: Color,
    val errBg: Color
)

val LightZwrtPalette = ZwrtPalette(
    isDark = false,
    bg = Color(0xFFF4F6F9),
    card = Color(0xFFFFFFFF),
    cardAlt = Color(0xFFEFF6FF),
    mutedBg = Color(0xFFF1F5F9),
    text = Color(0xFF1A202C),
    sub = Color(0xFF64748B),
    border = Color(0xFFE2E8F0),
    brand = Color(0xFF0072FF),
    brandDark = Color(0xFF0052B4),
    ok = Color(0xFF059669),
    okBg = Color(0xFFECFDF5),
    warn = Color(0xFFD97706),
    warnBg = Color(0xFFFEF3C7),
    err = Color(0xFFDC2626),
    errBg = Color(0xFFFEF2F2)
)

val DarkZwrtPalette = ZwrtPalette(
    isDark = true,
    bg = Color(0xFF0B1120),
    card = Color(0xFF151E32),
    cardAlt = Color(0xFF1E2D4A),
    mutedBg = Color(0xFF0F172A),
    text = Color(0xFFF1F5F9),
    sub = Color(0xFF94A3B8),
    border = Color(0xFF26334D),
    brand = Color(0xFF3898FF),
    brandDark = Color(0xFF1D6CE0),
    ok = Color(0xFF34D399),
    okBg = Color(0x2E065F46),
    warn = Color(0xFFFBBF24),
    warnBg = Color(0x2E92400E),
    err = Color(0xFFF87171),
    errBg = Color(0x2E991B1B)
)

val LocalZwrtPalette = staticCompositionLocalOf { LightZwrtPalette }

@Composable
fun ZwrtTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val palette = if (darkTheme) DarkZwrtPalette else LightZwrtPalette
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.brand,
            background = palette.bg,
            surface = palette.card,
            onSurface = palette.text
        )
    } else {
        lightColorScheme(
            primary = palette.brand,
            background = palette.bg,
            surface = palette.card,
            onSurface = palette.text
        )
    }
    CompositionLocalProvider(LocalZwrtPalette provides palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
fun ZwrtBrandLogo(modifier: Modifier = Modifier.size(28.dp)) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(Color(0xFF0052B4), Color(0xFF1ABEFF)))),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(16.dp)) {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * 0.18f, h * 0.25f)
                lineTo(w * 0.80f, h * 0.25f)
                lineTo(w * 0.24f, h * 0.78f)
                lineTo(w * 0.84f, h * 0.78f)
            }
            drawPath(
                path = path,
                color = Color.White,
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawCircle(
                color = Color(0xFF7CF6D4),
                radius = 2.dp.toPx(),
                center = Offset(w * 0.83f, h * 0.24f)
            )
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    fg: Color,
    bg: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

// Anti-Truncation Rule #1: Vertical 2-column summary card (Top icon + status pill, Bottom full-width title + wrapped subtitle)
@Composable
fun VerticalSummaryTile(
    icon: ImageVector,
    pillText: String,
    pillFg: Color,
    pillBg: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.border),
        modifier = modifier
            .wrapContentHeight()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(p.cardAlt),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = p.brand, modifier = Modifier.size(19.dp))
                }
                StatusPill(text = pillText, fg = pillFg, bg = pillBg)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    color = p.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 18.sp
                )
                Text(
                    text = subtitle,
                    color = p.sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

// Anti-Truncation Rule #2: Whole-card tap target + slim 18dp right arrow (zero fat button stealing width, zero ellipsis!)
@Composable
fun WholeRowNavCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badgeText: String? = null,
    onClick: () -> Unit
) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.border),
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.cardAlt),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = p.brand, modifier = Modifier.size(20.dp))
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        color = p.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 19.sp
                    )
                    if (!badgeText.isNullOrBlank()) {
                        StatusPill(text = badgeText, fg = p.brand, bg = p.cardAlt)
                    }
                }
                Text(
                    text = subtitle,
                    color = p.sub,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = p.sub,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun ZwrtCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.border),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
            content = content
        )
    }
}

// Two-Tier Progressive Disclosure: Collapsed by default on all secondary config screens
@Composable
fun CollapsibleAdvancedCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = p.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = if (expanded) "收起" else "展开",
                        color = p.sub,
                        fontSize = 12.sp
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = p.sub,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.card)
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp, top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Divider(color = p.border, thickness = 1.dp)
                    content()
                }
            }
        }
    }
}

@Composable
fun SubPageTopBar(
    title: String,
    onBack: () -> Unit,
    saveText: String = "保存应用",
    saving: Boolean = false,
    lockedText: String? = null,
    onLockedClick: (() -> Unit)? = null,
    onSave: (() -> Unit)? = null
) {
    val p = LocalZwrtPalette.current
    Surface(
        color = p.card,
        shadowElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Icon(Icons.Rounded.ChevronLeft, contentDescription = null, tint = p.text, modifier = Modifier.size(20.dp))
                Text("返回", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            Text(
                text = title,
                color = p.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
            )
            if (lockedText != null) {
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = p.warnBg,
                    border = BorderStroke(1.dp, p.warn),
                    modifier = Modifier
                        .clip(RoundedCornerShape(11.dp))
                        .clickable { onLockedClick?.invoke() }
                ) {
                    Text(
                        text = lockedText,
                        color = p.warn,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            } else if (onSave != null) {
                Button(
                    onClick = onSave,
                    enabled = !saving,
                    shape = RoundedCornerShape(11.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp)
                ) {
                    Text(if (saving) "提交中" else saveText, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Spacer(modifier = Modifier.width(56.dp))
            }
        }
    }
}

@Composable
fun WifiOnlyLockBanner(featureTitle: String) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = p.warnBg,
        border = BorderStroke(1.dp, p.warn),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "已锁定修改：需连接路由器 Wi-Fi",
                color = p.warn,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "当前手机未直接连接本路由器局域网 Wi-Fi（处于移动数据或异地远程通道）。为防止修改${featureTitle}导致外网中断后无法恢复，当前仅允许只读查看，连接本路由 Wi-Fi 后自动解锁修改。",
                color = p.text,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
fun ZwrtSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    danger: Boolean = false,
    onCheckedChange: (Boolean) -> Unit
) {
    val p = LocalZwrtPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                color = if (danger) p.err else p.text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 18.sp
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = p.sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = if (danger) p.err else p.brand
            )
        )
    }
}

@Composable
fun ZwrtTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    enabled: Boolean = true,
    isPassword: Boolean = false,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    val p = LocalZwrtPalette.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, color = p.sub, fontSize = 12.sp)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            placeholder = if (placeholder.isNotEmpty()) ({ Text(placeholder, fontSize = 13.sp, color = p.sub) }) else null,
            singleLine = true,
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = LocalTextStyle.current.copy(fontSize = 13.5.sp, color = p.text),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = p.brand,
                unfocusedBorderColor = p.border,
                disabledBorderColor = p.border,
                disabledTextColor = p.text,
                focusedContainerColor = p.mutedBg,
                unfocusedContainerColor = p.mutedBg,
                disabledContainerColor = p.mutedBg
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun SegmentedRow(
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit
) {
    val p = LocalZwrtPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        options.forEach { (key, label) ->
            val active = key == selectedKey
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (active) p.cardAlt else p.mutedBg,
                border = BorderStroke(1.2.dp, if (active) p.brand else p.border),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(key) }
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp)
                ) {
                    Text(
                        text = label,
                        color = if (active) p.brand else p.text,
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}
