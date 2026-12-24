package com.antharmaya.siphon.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.SiphonFormatters
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.ui.engine.MarkState
import com.antharmaya.siphon.ui.engine.StreamMark
import com.antharmaya.siphon.ui.theme.Night

/** The folder below. Deep water above the app's black; what is in it is shown like the Library, and nothing of it anywhere else. */
@Composable
fun BelowScreen(items: List<LibraryItem>, onClose: () -> Unit, onAdd: () -> Unit, onOpen: (LibraryItem) -> Unit, onOut: (LibraryItem) -> Unit, onChooseKey: () -> Unit = {}, onOff: () -> Unit = {}, onDelete: (LibraryItem) -> Unit) {
    // Its own logo, held, is where the folder itself is looked after: no setting anywhere else says it exists.
    var own by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<LibraryItem?>(null) }
    var sure by remember { mutableStateOf<LibraryItem?>(null) }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF12406B), Color(0xFF0A2342), Color(0xFF050D1C)))).statusBarsPadding()) {
        Row(Modifier.padding(20.dp, 12.dp).fillMaxWidth().height(52.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Tap({}, onHold = { own = true }, holdLabel = say(R.string.what_you_can_do)) { StreamMark(MarkState.REST, 40.dp) }
            Big(say(R.string.below), 26.sp, Modifier.weight(1f), maxLines = 1)
            RoundButton(R.drawable.ph_plus, say(R.string.below_bring), onAdd, bg = Color.White.copy(alpha = .1f))
            RoundButton(R.drawable.ph_x, say(R.string.close), onClose, bg = Color.White.copy(alpha = .1f))
        }
        if (items.isEmpty()) Say(say(R.string.below_empty), Night.Ink.copy(alpha = .8f), 17.sp, modifier = Modifier.padding(24.dp))
        else LazyVerticalGrid(GridCells.Adaptive(110.dp), contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(items, { it.uri }) { i ->
                Tap({ onOpen(i) }, Modifier.aspectRatio(1f), i.title, onHold = { held = i }, holdLabel = say(R.string.what_you_can_do)) {
                    Box(Modifier.fillMaxSize().clip(rounded(18.dp))) { Picture(i.pictures, i.name, Modifier.fillMaxSize(), i.kind, label = extension(i.name).takeIf { i.kind == LibraryItem.Kind.FILE }) }
                }
            }
        }
    }
    held?.let { i ->
        DeedSheet(i.title, SiphonFormatters.formatBytes(i.size), listOf(
            Deed(R.drawable.ph_arrow_line_up, say(R.string.below_out)) { onOut(i) },
            Deed(R.drawable.ph_trash, say(R.string.delete), Night.Bad) { sure = i },
        ), { held = null }) { Picture(i.pictures, i.name, Modifier.fillMaxSize(), i.kind) }
    }
    // Turning it off is offered once the folder is empty; until then the sheet says so instead.
    if (own) DeedSheet(say(R.string.below), if (items.isEmpty()) "" else say(R.string.below_off_first), listOfNotNull(
        Deed(R.drawable.ph_image, say(R.string.below_choose_again)) { own = false; onChooseKey() },
        Deed(R.drawable.ph_x, say(R.string.below_off)) { own = false; onOff() }.takeIf { items.isEmpty() },
    ), { own = false }) { Box(Modifier.fillMaxSize(), Alignment.Center) { StreamMark(MarkState.REST, 56.dp) } }
    // Gone for good is asked once more, in its own place.
    sure?.let { i -> AskSheet(say(R.string.really), i.title, say(R.string.delete), say(R.string.cancel)) { yes -> sure = null; if (yes) onDelete(i) } }
}
