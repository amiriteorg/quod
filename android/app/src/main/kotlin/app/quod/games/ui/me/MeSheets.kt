package app.quod.games.ui.me

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.currentLocale
import app.quod.games.ui.state.Accomplishment
import app.quod.games.ui.state.Trophy
import app.quod.games.ui.theme.theme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** One trophy, large: what it asks and when it was earned. SudokuGame `TrophyDetail`. */
@Composable
fun TrophyDetail(trophy: Trophy, earned: Instant?) {
    val t = theme
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Medallion(trophy.symbol, earned != null, 84.dp)
        Text(trophy.name, style = t.ui(22f, FontWeight.SemiBold), color = t.palette.ink)
        Text(trophy.detail, style = t.ui(15f), color = t.palette.inkSoft, textAlign = TextAlign.Center)
        earned?.let {
            val day = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(currentLocale).format(it.atZone(ZoneId.systemDefault()))
            Text("Earned $day", style = t.ui(13f), color = t.palette.accent)
        }
    }
}

/** All three tiers of an accomplishment. SudokuGame `AccomplishmentDetailSheet`, without rewards. */
@Composable
fun AccomplishmentDetail(a: Accomplishment, value: Int?) {
    val t = theme
    val p = t.palette
    val reached = a.tier(value)
    Column(
        Modifier.fillMaxWidth().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(Modifier.size(68.dp).background(p.accent.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
            QIcon(QuodIcons.symbol(a.symbol), p.accent, 30.dp)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(a.name, style = t.ui(22f, FontWeight.SemiBold), color = p.ink)
            Text(
                when (reached) {
                    0 -> "Not started"
                    3 -> "All three tiers complete"
                    else -> "Tier $reached of 3"
                },
                style = t.ui(14f), color = p.inkSoft,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            a.tiers.forEachIndexed { i, goal ->
                val done = reached > i
                val shape = RoundedCornerShape(if (t.isPixel) 2.dp else 14.dp)
                Row(
                    Modifier.fillMaxWidth().background(p.surface, shape).border(0.5.dp, if (done) p.accent.copy(alpha = 0.5f) else p.hairline, shape).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    QIcon(if (done) QuodIcons.CheckCircle else QuodIcons.Circle, if (done) p.accent else p.inkFaint, 22.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Tier ${i + 1}", style = t.ui(12f, FontWeight.SemiBold), color = p.inkSoft)
                        Text(a.detail(goal), style = t.ui(15f), color = p.ink)
                    }
                }
            }
        }
    }
}
