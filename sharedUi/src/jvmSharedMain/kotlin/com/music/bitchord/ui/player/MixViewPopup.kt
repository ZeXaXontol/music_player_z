package com.music.bitchord.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.music.bitchord.ui.graphics.toImageBitmap
import com.music.bitchord.ui.graphics.forPixelAccess
import coil3.request.SuccessResult
import coil3.request.ImageRequest
import coil3.compose.LocalPlatformContext
import coil3.SingletonImageLoader
import com.music.bitchord.data.settings.MixDeck
import com.music.bitchord.data.settings.MixTransitionView
import com.music.bitchord.playback.smart.TransitionCurve
import com.music.bitchord.sharedui.resources.*
import com.music.bitchord.ui.components.optimizedHazeEffect
import com.music.bitchord.ui.utils.containSheetGestures
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val PopupShape = RoundedCornerShape(24.dp)
private val ScrimColor = Color.Black.copy(alpha = 0.6f)
private val PopupColor = Color(0xFF0D0D0D)
private val PopupMaxWidth = 480.dp

/** The decks' geometry: the whole well, each deck, and the gap between them. */
private val DecksHeight = 288.dp
private val DeckHeight = 110.dp
private val DeckTop = 16.dp
private val DeckBottomInset = 34.dp

/** The DJ deck palette: lows, mids, highs, the transition frame and the faders. */
private val LowColor = Color(0xFF2E45E6)
private val MidColor = Color(0xFFE08B35)
private val HighColor = Color(0xFFF1DDC4)

/** One deck's waveform layers, lows outermost. */
private class WaveColors(val low: Color, val mid: Color, val high: Color)

/** The reference palette, until a cover's own colours are in. */
private val DefaultWaveColors = WaveColors(LowColor, MidColor, HighColor)
private val FrameColor = Color(0xFF3A9BDC)
private val FaderColor = Color(0xFFF2C230)
private val PanelColor = Color(0xFF1E1E1E)
private val ChipColor = Color(0xFF2A2A2A)
private val SecondaryText = Color.White.copy(alpha = 0.55f)

/**
 * Where the blend sits across the deck's width. Matches the controller's
 * MIX_VIEW_CONTEXT: the waveforms cover the overlap plus 0.24 of it either side.
 */
private const val ContextFraction = 0.24f
private const val BoxStart = ContextFraction / (1f + 2f * ContextFraction)
private const val BoxEnd = 1f - BoxStart

/** The longest hand-sized blend offered: eight bars, the advanced planner's beat ceiling. */
private const val MAX_MIX_BARS = 32

/** The blend lengths the steppers offer, in bars: one phrase up to a long mix. */
private val MIX_BAR_STEPS = intArrayOf(4, 8, 16, 32)

private fun shorterMixBars(bars: Int): Int = MIX_BAR_STEPS.lastOrNull { it < bars } ?: 1

private fun longerMixBars(bars: Int): Int = MIX_BAR_STEPS.firstOrNull { it > bars } ?: MAX_MIX_BARS

/** Opacity of audio either side of the blend that is not sounding: the incoming lead-in, the outgoing tail. */
private const val SilentAlpha = 0.32f

/**
 * The Automix mix view: both tracks' waveforms, lows in blue, mids orange and
 * highs cream, laid over each other where the blend overlaps them, with the
 * faders the blend rides drawn in yellow and the playhead moving through it.
 *
 * A popup card over a dimmed player, opened from the "Mixing" label or the
 * player's menu. [view] is held by the caller while it closes, and is null
 * while a popup opened by hand waits on its first plan; [visible] is what opens
 * and closes it.
 */
@OptIn(ExperimentalHazeMaterialsApi::class, ExperimentalHazeApi::class)
@Composable
internal fun MixViewPopup(
    view: MixTransitionView?,
    visible: Boolean,
    /** False once the blend has finished: the popup stays up on its last frame, without a playhead. */
    live: Boolean,
    hazeState: HazeState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** Whether the upcoming handoff has been placed by hand. */
    manualPlacement: Boolean = false,
    /** Moves the upcoming handoff to this outgoing-track second; null hides the controls. */
    onSetPlacement: ((Double) -> Unit)? = null,
    /** Hands the upcoming handoff back to the automatic planner. */
    onResetPlacement: (() -> Unit)? = null,
    /** Sizes the upcoming blend to this many bars; null hides the length control. */
    onSetLength: ((Int) -> Unit)? = null,
    /** Starts the incoming track at this incoming-track second; null hides the cue control. */
    onSetCue: ((Double) -> Unit)? = null,
    /** Picks the upcoming pair's fader shape; null hides the curve control. */
    onSetCurve: ((TransitionCurve) -> Unit)? = null,
) {
    val progress = PlayerSettings.smartMixProgress.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(visible) { shown = visible }
    val scrimAlpha by animateFloatAsState(if (shown) 1f else 0f, tween(200), label = "mixViewScrim")
    val reduceDynamicBlur by PlayerSettings.reduceDynamicBlur.collectAsStateWithLifecycle()

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (visible) {
                    Modifier
                        .containSheetGestures()
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                            onClick = onDismiss,
                        )
                } else {
                    Modifier
                },
            )
            .background(ScrimColor.copy(alpha = ScrimColor.alpha * scrimAlpha)),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(
            visible = shown,
            enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = FastOutSlowInEasing), initialScale = 0.92f),
            exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.95f),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = PopupMaxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 26.dp)
                    .clip(PopupShape)
                    .then(
                        if (reduceDynamicBlur) {
                            Modifier.background(PopupColor)
                        } else {
                            Modifier
                                .optimizedHazeEffect(
                                    state = hazeState,
                                    style = HazeMaterials.regular(PopupColor),
                                ) {
                                    // Laid beside the player, never in it, so every
                                    // one of its sources — see [liveMenuFrost].
                                    canDrawArea = { true }
                                }
                                .background(PopupColor.copy(alpha = 0.94f))
                        },
                    )
                    // Taps on the card are the card's, not the scrim's.
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {},
                    )
                    .padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MixViewContent(
                    view = view ?: PlaceholderView,
                    progress = progress,
                    live = live,
                    manualPlacement = manualPlacement,
                    onSetPlacement = onSetPlacement,
                    onResetPlacement = onResetPlacement,
                    onSetLength = onSetLength,
                    onSetCue = onSetCue,
                    onSetCurve = onSetCurve,
                )
            }
        }
    }
}

/** What the popup draws before its first plan lands: two decks of nothing yet, both still being worked out. */
private val PlaceholderDeck = MixDeck(
    title = "",
    artist = "",
    artworkUrl = null,
    bpm = 0.0,
    key = "",
    durationMs = 0L,
    waveStart = 0.0,
    waveEnd = 0.0,
    analysing = true,
)
private val PlaceholderView = MixTransitionView(
    outgoing = PlaceholderDeck,
    incoming = PlaceholderDeck,
    outStart = 0.0,
    outEnd = 1.0,
    inStart = 0.0,
    inEnd = 1.0,
    beats = 0,
    beatMarks = FloatArray(0),
    fadeOut = FloatArray(0),
    fadeIn = FloatArray(0),
)

/** The popup's body: the outgoing track, both decks, the incoming track. */
@Composable
internal fun MixViewContent(
    view: MixTransitionView,
    progress: State<Float>,
    live: Boolean = true,
    manualPlacement: Boolean = false,
    onSetPlacement: ((Double) -> Unit)? = null,
    onResetPlacement: (() -> Unit)? = null,
    onSetLength: ((Int) -> Unit)? = null,
    onSetCue: ((Double) -> Unit)? = null,
    onSetCurve: ((TransitionCurve) -> Unit)? = null,
) {
    val sweep = rememberSkeletonSweep(
        view.outgoing.analysing || view.incoming.analysing || view.outgoing.decoding || view.incoming.decoding,
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        DeckHeader(view.outgoing, sweep, Modifier.padding(horizontal = 14.dp))
        Spacer(Modifier.height(12.dp))
        MixDecks(
            view = view,
            progress = progress,
            live = live,
            sweep = sweep,
            onSetPlacement = onSetPlacement,
            onSetLength = onSetLength,
            onSetCue = onSetCue,
        )
        Spacer(Modifier.height(12.dp))
        DeckHeader(view.incoming, sweep, Modifier.padding(horizontal = 14.dp))
        // The incoming side is the listener's too: where it starts, and the
        // shape the blend rides, both editable before the blend arms.
        if (!live && onSetCue != null) {
            Spacer(Modifier.height(12.dp))
            MixCueControl(view, onSetCue)
        }
        if (!live && onSetCurve != null) {
            Spacer(Modifier.height(10.dp))
            MixCurveControl(view.curve, onSetCurve)
        }
        // Only for the upcoming mix, never one already playing, and only once
        // the outgoing tempo is known well enough to size a bar.
        if (!live && onSetPlacement != null && onResetPlacement != null && view.outgoing.bpm > 0) {
            Spacer(Modifier.height(14.dp))
            MixPositionControls(
                outEnd = view.outEnd,
                bpm = view.outgoing.bpm,
                manual = manualPlacement,
                onSetPlacement = onSetPlacement,
                onResetPlacement = onResetPlacement,
            )
        }
    }
}

/**
 * Where the incoming track starts, editable anywhere in it: a full-track
 * slider that snaps to the incoming grid, plus four-bar nudges. The
 * outgoing handoff does not move, so this only changes the incoming side.
 */
@Composable
private fun MixCueControl(view: MixTransitionView, onSetCue: (Double) -> Unit) {
    val bpm = if (view.incoming.bpm > 0) view.incoming.bpm else view.outgoing.bpm
    val barSeconds = mixBarSeconds(bpm)
    val duration = view.incoming.durationMs / 1000.0
    val last = (duration - 1.0).coerceAtLeast(0.0)
    var value by remember(view.inStart) { mutableFloatStateOf(view.inStart.toFloat().coerceIn(0f, last.toFloat())) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Next song starts",
                color = SecondaryText,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = cueTime(value.toDouble()),
                color = FrameColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        if (barSeconds > 0.0 && last > 0.0) {
            Slider(
                value = value,
                onValueChange = { value = it },
                onValueChangeFinished = {
                    val bar = (value / barSeconds.toFloat()).roundToInt()
                    onSetCue((bar * barSeconds).coerceIn(0.0, last))
                },
                valueRange = 0f..last.toFloat(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MixPositionChip(
                    text = "−4 bars",
                    enabled = true,
                    active = false,
                    onClick = { onSetCue((view.inStart - 4 * barSeconds).coerceAtLeast(0.0)) },
                )
                MixPositionChip(
                    text = "+4 bars",
                    enabled = true,
                    active = false,
                    onClick = { onSetCue((view.inStart + 4 * barSeconds).coerceAtMost(last)) },
                )
            }
        }
    }
}

/** The fader shapes the listener can pick for a pair, as chips. */
@Composable
private fun MixCurveControl(selected: TransitionCurve, onSetCurve: (TransitionCurve) -> Unit) {
    val options = listOf(
        TransitionCurve.AUTO to "Auto",
        TransitionCurve.SMOOTH to "Smooth",
        TransitionCurve.VOCAL_DUCK to "Vocal duck",
        TransitionCurve.BASS_SWAP to "Bass swap",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = "Blend style", color = SecondaryText, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (curve, label) ->
                MixPositionChip(
                    text = label,
                    enabled = true,
                    active = selected == curve,
                    onClick = { onSetCurve(curve) },
                )
            }
        }
    }
}

private fun cueTime(seconds: Double): String {
    val whole = seconds.roundToInt().coerceAtLeast(0)
    return "${whole / 60}:${(whole % 60).toString().padStart(2, '0')}"
}

/**
 * The hand-placement controls: nudge the blend a bar either way, or hand it
 * back to the planner. The blend's shape, tempo match and cue are the
 * planner's; only the point it lands on is the listener's.
 */
@Composable
private fun MixPositionControls(
    outEnd: Double,
    bpm: Double,
    manual: Boolean,
    onSetPlacement: (Double) -> Unit,
    onResetPlacement: () -> Unit,
) {
    val barSeconds = if (bpm > 0) 4.0 * 60.0 / bpm else 0.0
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.mix_edit_title),
            color = SecondaryText,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MixPositionChip(
                text = stringResource(Res.string.mix_edit_earlier),
                enabled = barSeconds > 0.0,
                active = false,
                onClick = { onSetPlacement(outEnd - barSeconds) },
            )
            MixPositionChip(
                text = stringResource(Res.string.mix_edit_auto),
                enabled = manual,
                active = !manual,
                onClick = onResetPlacement,
            )
            MixPositionChip(
                text = stringResource(Res.string.mix_edit_later),
                enabled = barSeconds > 0.0,
                active = false,
                onClick = { onSetPlacement(outEnd + barSeconds) },
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(Res.string.mix_edit_hint),
            color = SecondaryText,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun MixPositionChip(
    text: String,
    enabled: Boolean,
    active: Boolean,
    onClick: () -> Unit,
) {
    val color = when {
        !enabled -> Color.White.copy(alpha = 0.24f)
        active -> FrameColor
        else -> Color.White.copy(alpha = 0.78f)
    }
    Text(
        text = text,
        color = color,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) FrameColor.copy(alpha = 0.16f) else ChipColor)
            .clickable(
                enabled = enabled,
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** The skeletons' sweep, 0..1, running only while something on the card is still coming. */
@Composable
private fun rememberSkeletonSweep(active: Boolean): State<Float> {
    if (!active) return remember { mutableFloatStateOf(0f) }
    return rememberInfiniteTransition(label = "mixSkeleton").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(SKELETON_SWEEP_MS, easing = LinearEasing)),
        label = "mixSkeletonSweep",
    )
}

private const val SKELETON_SWEEP_MS = 1400

/** The skeletons' grey on the dark card, and the highlight that sweeps across it. */
private val SkeletonBase = Color.White.copy(alpha = 0.08f)
private val SkeletonHighlight = Color.White.copy(alpha = 0.18f)

/** The highlight band across [width] at [sweep]: from fully off one edge to fully off the other. */
private fun skeletonBrush(width: Float, sweep: Float): Brush {
    val band = width * 0.5f
    val startX = -band + sweep * (width + band * 2)
    return Brush.horizontalGradient(
        colors = listOf(SkeletonBase, SkeletonHighlight, SkeletonBase),
        startX = startX,
        endX = startX + band,
    )
}

/** A placeholder block, the sweep read in draw so it never recomposes the card. */
@Composable
private fun SkeletonBlock(sweep: State<Float>, modifier: Modifier, shape: Shape = RoundedCornerShape(4.dp)) {
    Box(
        modifier
            .clip(shape)
            .drawBehind { drawRect(skeletonBrush(size.width, sweep.value)) },
    )
}

@Composable
private fun DeckHeader(deck: MixDeck, sweep: State<Float>, modifier: Modifier = Modifier) {
    // Only the placeholder has no title: a real track always knows its own name.
    val unknown = deck.title.isEmpty() && deck.analysing
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (unknown) {
            SkeletonBlock(sweep, Modifier.size(46.dp), RoundedCornerShape(6.dp))
        } else {
            AsyncImage(
                model = deck.artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.08f)),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (unknown) {
                SkeletonBlock(sweep, Modifier.fillMaxWidth(0.62f).height(15.dp))
                Spacer(Modifier.height(7.dp))
                SkeletonBlock(sweep, Modifier.fillMaxWidth(0.38f).height(12.dp))
            } else {
                Text(
                    text = deck.title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = deck.artist,
                    color = SecondaryText,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        // Still being analysed: the tempo and key it will have, as skeletons,
        // beside whatever duration is already known.
        if (deck.analysing) {
            Column(horizontalAlignment = Alignment.End) {
                SkeletonBlock(sweep, Modifier.width(48.dp).height(13.dp))
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SkeletonBlock(sweep, Modifier.width(24.dp).height(15.dp))
                    if (deck.durationMs > 0L) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = formatDeckDuration(deck.durationMs),
                            color = SecondaryText,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        } else {
            DeckNumbers(deck)
        }
    }
}

/** A measured deck's tempo, key and length, right-aligned beside its title. */
@Composable
private fun DeckNumbers(deck: MixDeck) {
    Column(horizontalAlignment = Alignment.End) {
        if (deck.bpm > 0) {
            Text(
                text = stringResource(Res.string.mix_view_bpm, deck.bpm.roundToInt()),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(5.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            camelotOf(deck.key)?.let { camelot ->
                Text(
                    text = camelot.code,
                    color = Color(0xFF151515),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(camelot.color)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = formatDeckDuration(deck.durationMs),
                color = SecondaryText,
                fontSize = 13.sp,
            )
        }
    }
}

/** The two waveform decks, the transition frame across them, and the blend's length under them. */
@Composable
private fun MixDecks(
    view: MixTransitionView,
    progress: State<Float>,
    live: Boolean,
    sweep: State<Float>,
    onSetPlacement: ((Double) -> Unit)? = null,
    onSetLength: ((Int) -> Unit)? = null,
    onSetCue: ((Double) -> Unit)? = null,
) {
    val outColors = rememberWaveColors(view.outgoing.artworkUrl)
    val inColors = rememberWaveColors(view.incoming.artworkUrl)
    val pending = view.outgoing.analysing || view.incoming.analysing
    val bpm = view.outgoing.bpm
    val barSeconds = mixBarSeconds(bpm)
    val inBarSeconds = mixBarSeconds(if (view.incoming.bpm > 0) view.incoming.bpm else bpm)
    val inDurationSeconds = (view.incoming.durationMs / 1000.0).takeIf { it > 0 } ?: 0.0
    val currentOutEnd by rememberUpdatedState(view.outEnd)
    val currentOutStart by rememberUpdatedState(view.outStart)
    val currentInCue by rememberUpdatedState(view.inStart)
    val currentInEnd by rememberUpdatedState(view.inEnd)
    // Dragging the waves is a timeline scrub: pull them right and the fixed
    // frame sits on earlier music, so the handoff moves earlier. Steps are whole
    // bars, the same unit the planner snaps the downbeat to.
    val moveDecks = if (!live && onSetPlacement != null && barSeconds > 0) {
        Modifier.pointerInput(bpm) {
            var baseEnd = 0.0
            var totalDx = 0f
            var lastEnd = 0.0
            var pxPerSecond = 1f
            detectHorizontalDragGestures(
                onDragStart = {
                    baseEnd = currentOutEnd
                    val span = currentOutEnd - currentOutStart
                    val context = span * ContextFraction
                    pxPerSecond = (size.width / ((span + 2 * context).toFloat())).coerceAtLeast(1f)
                    totalDx = 0f
                    lastEnd = baseEnd
                },
                onHorizontalDrag = { change, dx ->
                    change.consume()
                    totalDx += dx
                    val end = mixAnchorAfterDrag(baseEnd, totalDx, pxPerSecond, barSeconds)
                    if (end != lastEnd) {
                        lastEnd = end
                        onSetPlacement?.invoke(end)
                    }
                },
            )
        }
    } else {
        Modifier
    }
    // The incoming deck drags its own timeline: pull the wave right and the
    // cue sits on earlier music. Whole bars of the incoming grid, anywhere
    // from the intro to the last chorus.
    val moveIncoming = if (!live && onSetCue != null && inBarSeconds > 0 && inDurationSeconds > 0) {
        Modifier.pointerInput(inBarSeconds, inDurationSeconds) {
            var baseCue = 0.0
            var totalDx = 0f
            var lastCue = 0.0
            var pxPerSecond = 1f
            detectHorizontalDragGestures(
                onDragStart = {
                    baseCue = currentInCue
                    val span = (currentInEnd - currentInCue).coerceAtLeast(0.5)
                    val context = span * ContextFraction
                    pxPerSecond = (size.width / ((span + 2 * context).toFloat())).coerceAtLeast(1f)
                    totalDx = 0f
                    lastCue = baseCue
                },
                onHorizontalDrag = { change, dx ->
                    change.consume()
                    totalDx += dx
                    val cue = mixCueAfterDrag(baseCue, totalDx, pxPerSecond, inBarSeconds, inDurationSeconds)
                    if (cue != lastCue) {
                        lastCue = cue
                        onSetCue?.invoke(cue)
                    }
                },
            )
        }
    } else {
        Modifier
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(DecksHeight),
    ) {
        val width = maxWidth
        val panelStart = width * BoxStart
        val panelWidth = width * (BoxEnd - BoxStart)
        // The grey well behind the overlap, from above the top deck to under the chip.
        Box(
            Modifier
                .offset(x = panelStart, y = 0.dp)
                .width(panelWidth)
                .height(DecksHeight - 20.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(PanelColor.copy(alpha = 0.85f)),
        )
        Canvas(Modifier.fillMaxSize().then(moveDecks)) {
            val deckHeight = DeckHeight.toPx()
            val topDeck = DeckTop.toPx()
            val bottomDeck = size.height - DeckBottomInset.toPx() - deckHeight
            drawDeck(view, outgoing = true, top = topDeck, height = deckHeight, colors = outColors, sweep = sweep)
            drawDeck(view, outgoing = false, top = bottomDeck, height = deckHeight, colors = inColors, sweep = sweep)
            // The playhead, through both decks at once: they are the same moment.
            // Gone once the blend is over rather than parked at its end.
            if (live) {
                val x = size.width * (BoxStart + (BoxEnd - BoxStart) * progress.value.coerceIn(0f, 1f))
                drawLine(
                    color = Color.White.copy(alpha = 0.9f),
                    start = Offset(x, topDeck - 6.dp.toPx()),
                    end = Offset(x, bottomDeck + deckHeight + 6.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }
        }
        // A drag target over just the incoming deck, so moving its wave edits
        // the cue rather than the outgoing handoff.
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(y = DecksHeight - DeckBottomInset - DeckHeight)
                .fillMaxWidth()
                .height(DeckHeight)
                .then(moveIncoming),
        )
        // The blend's length, now a control as well as a readout: drag it or use
        // the little steppers to resize the mix by whole bars.
        val beats = view.beats
        val bars = mixBarsFor(beats, view.outEnd - view.outStart, barSeconds)
        val canResize = !live && !pending && onSetLength != null && barSeconds > 0
        val currentBars by rememberUpdatedState(bars)
        val resizeModifier = if (canResize) {
            Modifier.pointerInput(bpm) {
                val step = 22.dp.toPx()
                var baseBars = 0
                var totalDx = 0f
                var lastBars = 0
                detectHorizontalDragGestures(
                    onDragStart = {
                        baseBars = currentBars
                        totalDx = 0f
                        lastBars = baseBars
                    },
                    onHorizontalDrag = { change, dx ->
                        change.consume()
                        totalDx += dx
                        val next = mixBarsAfterDrag(baseBars, totalDx, step, 1, MAX_MIX_BARS)
                        if (next != lastBars) {
                            lastBars = next
                            onSetLength?.invoke(next)
                        }
                    },
                )
            }
        } else {
            Modifier
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(x = width * ((BoxStart + BoxEnd) / 2f) - width / 2)
                .then(resizeModifier)
                .clip(RoundedCornerShape(14.dp))
                .background(ChipColor)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            // The blend's length is the planner's guess until both tracks are measured.
            if (pending) {
                SkeletonBlock(sweep, Modifier.width(44.dp).height(13.dp))
            } else {
                if (canResize) {
                    LengthStep("−") { onSetLength?.invoke(shorterMixBars(bars)) }
                }
                Text(
                    text = when {
                        beats <= 0 -> stringResource(Res.string.mix_view_seconds, (view.outEnd - view.outStart).roundToInt())
                        bars == 1 -> stringResource(Res.string.mix_view_one_bar)
                        else -> stringResource(Res.string.mix_view_bars, bars)
                    },
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                if (canResize) {
                    LengthStep("+") { onSetLength?.invoke(longerMixBars(bars)) }
                }
            }
        }
    }
}

/** A small tap target beside the length readout, for resizing without a drag. */
@Composable
private fun LengthStep(glyph: String, onClick: () -> Unit) {
    Text(
        text = glyph,
        color = FrameColor,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClick,
            )
            .padding(horizontal = 6.dp),
    )
}

/**
 * One deck: the waveform across the whole width, its frame over the blend,
 * the beat grid inside the frame and the fader line along it.
 *
 * The outgoing frame is open on the left — the track was already playing — and
 * the incoming one on the right, where it plays on; the fader runs along the
 * frame's edge between full (the centre line) and silent (its floor).
 */
private fun DrawScope.drawDeck(
    view: MixTransitionView,
    outgoing: Boolean,
    top: Float,
    height: Float,
    colors: WaveColors,
    sweep: State<Float>,
) {
    val deck = if (outgoing) view.outgoing else view.incoming
    val boxLeft = size.width * BoxStart
    val boxRight = size.width * BoxEnd
    val boxWidth = boxRight - boxLeft
    val centre = top + height / 2f
    val floor = top + height
    val half = height / 2f * 0.86f
    val fader = if (outgoing) view.fadeOut else view.fadeIn

    // The beat grid, under everything.
    clipRect(boxLeft, top, boxRight, floor) {
        view.beatMarks.forEachIndexed { index, mark ->
            val x = boxLeft + boxWidth * mark
            drawLine(
                color = Color.White.copy(alpha = if (index % 4 == 0) 0.14f else 0.06f),
                start = Offset(x, top),
                end = Offset(x, floor),
                strokeWidth = 1.dp.toPx(),
            )
        }
    }

    val bins = deck.low.size
    // The span of this track the popup shows: the blend plus its context either side.
    val (blendStart, blendEnd) = if (outgoing) view.outStart to view.outEnd else view.inStart to view.inEnd
    val context = (blendEnd - blendStart) * ContextFraction
    val shownStart = blendStart - context
    val pxPerSecond = (size.width / ((blendEnd - blendStart) + 2 * context)).toFloat()
    if (bins > 0 && deck.waveEnd > deck.waveStart) {
        val secondsPerBin = (deck.waveEnd - deck.waveStart) / bins
        val column = (secondsPerBin * pxPerSecond).toFloat()
        val swap = view.bassSwapAt
        for (bin in 0 until bins) {
            val x = ((deck.waveStart + bin * secondsPerBin - shownStart) * pxPerSecond).toFloat()
            if (x + column < 0f || x > size.width) continue
            val mid = x + column / 2f
            val inBlend = mid in boxLeft..boxRight
            val blend = ((mid - boxLeft) / boxWidth).coerceIn(0f, 1f)
            val silent = if (outgoing) mid > boxRight else mid < boxLeft
            val alpha = when {
                silent -> SilentAlpha
                inBlend -> 0.55f + 0.45f * sample(fader, blend)
                else -> 1f
            }
            // The low end belongs to one deck at a time across a bass swap.
            val lowsOn = when {
                swap < 0f || !inBlend -> true
                outgoing -> blend < swap
                else -> blend >= swap
            }
            val width = column + 0.6f
            if (lowsOn) bar(x, width, centre, deck.low[bin] * half, colors.low.copy(alpha = alpha))
            bar(x, width, centre, deck.mid[bin] * half, colors.mid.copy(alpha = alpha))
            bar(x, width, centre, deck.high[bin] * half, colors.high.copy(alpha = alpha))
        }
    } else if (deck.analysing || deck.decoding) {
        // Still being analysed or decoded: a skeleton of a waveform where this one will be.
        drawWaveSkeleton(centre, half, sweep.value)
    } else {
        // Nothing coming — the decode failed: a flat line where the waveform would be.
        drawLine(
            color = colors.mid.copy(alpha = 0.35f),
            start = Offset(0f, centre),
            end = Offset(size.width, centre),
            strokeWidth = 1.dp.toPx(),
        )
    }

    // The frame: top edge, and the side where this track starts or ends.
    val frame = Stroke(width = 2.5.dp.toPx(), join = StrokeJoin.Round)
    val edge = Path().apply {
        if (outgoing) {
            moveTo(boxLeft, top)
            lineTo(boxRight, top)
            lineTo(boxRight, floor)
        } else {
            moveTo(boxLeft, floor)
            lineTo(boxLeft, top)
            lineTo(boxRight, top)
        }
    }
    drawPath(edge, FrameColor, style = frame)

    // The fader, along the frame.
    if (fader.isNotEmpty()) {
        val line = Path()
        fader.forEachIndexed { index, level ->
            val x = boxLeft + boxWidth * index / (fader.size - 1).coerceAtLeast(1)
            val y = floor - (floor - centre) * level
            if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        drawPath(line, FaderColor, style = frame)
    }
}

/**
 * A deck's waveform colours taken from its cover: the most vivid colour on the
 * outside (the lows), the colour furthest from it in hue in the middle, and a
 * pale tint of the first at the core. Each is lifted so it reads on the dark
 * card whatever the sleeve; a black-and-white sleeve gets greys.
 *
 * The reference palette holds until the cover's own colours are actually
 * known, then crossfades into them — never through a stand-in palette, which
 * is what made them look like they snapped in a few seconds late. Kept per
 * cover for the process, so reopening the popup on the same blend is instant.
 */
@Composable
private fun rememberWaveColors(artworkUrl: String?): WaveColors {
    val context = LocalPlatformContext.current
    var target by remember(artworkUrl) {
        mutableStateOf(artworkUrl?.let { WaveColorCache[it] } ?: DefaultWaveColors)
    }
    LaunchedEffect(artworkUrl) {
        val url = artworkUrl ?: return@LaunchedEffect
        if (WaveColorCache[url] != null) return@LaunchedEffect
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(128)
            .forPixelAccess()
            .build()
        val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)
            ?.image?.toImageBitmap() ?: return@LaunchedEffect
        val colors = withContext(Dispatchers.Default) { waveColorsOf(artworkMeshColors(bitmap)) }
        WaveColorCache[url] = colors
        target = colors
    }
    val fade = tween<Color>(WAVE_COLOR_FADE_MS, easing = FastOutSlowInEasing)
    val low by animateColorAsState(target.low, fade, label = "waveLow")
    val mid by animateColorAsState(target.mid, fade, label = "waveMid")
    val high by animateColorAsState(target.high, fade, label = "waveHigh")
    return WaveColors(low, mid, high)
}

/** Cover colours already worked out, by artwork URL. Two covers a blend; a handful a session. */
private val WaveColorCache = java.util.concurrent.ConcurrentHashMap<String, WaveColors>()

/** How long a deck's waveform takes to crossfade into its cover's colours. */
private const val WAVE_COLOR_FADE_MS = 900

private fun waveColorsOf(colors: List<Color>): WaveColors {
    val hsv = colors.map { hsvOf(it) }
    if (hsv.isEmpty()) return DefaultWaveColors
    val vivid = hsv.maxBy { it[1] * (0.4f + it[2]) }
    // A sleeve with no real colour in it: draw it in greys rather than tint them.
    if (vivid[1] < GREY_SATURATION) {
        return WaveColors(Color(0xFF7D7D86), Color(0xFFB9B9C2), Color(0xFFF2F2F5))
    }
    val contrast = hsv
        .filter { it !== vivid && it[1] >= GREY_SATURATION }
        .maxByOrNull { hueDistance(it[0], vivid[0]) * it[1] }
        ?.takeIf { hueDistance(it[0], vivid[0]) >= MIN_HUE_GAP }
        ?.get(0)
        // Nothing far enough round the wheel: a neighbour of the main hue, so the layers still part.
        ?: ((vivid[0] + 40f) % 360f)
    return WaveColors(
        low = Color.hsv(vivid[0], vivid[1].coerceIn(0.55f, 0.9f), 0.88f),
        mid = Color.hsv(contrast, 0.62f, 0.95f),
        high = Color.hsv(vivid[0], 0.16f, 1f),
    )
}

/** Below this saturation a colour reads as grey. */
private const val GREY_SATURATION = 0.14f

/** The least hue gap, in degrees, that keeps the mids apart from the lows. */
private const val MIN_HUE_GAP = 35f

private fun hueDistance(a: Float, b: Float): Float {
    val d = kotlin.math.abs(a - b) % 360f
    return if (d > 180f) 360f - d else d
}

/** [color] as hue (degrees), saturation and value. */
private fun hsvOf(color: Color): FloatArray {
    val r = color.red
    val g = color.green
    val b = color.blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * ((b - r) / delta + 2f)
        else -> 60f * ((r - g) / delta + 4f)
    }.let { if (it < 0f) it + 360f else it }
    return floatArrayOf(hue, if (max == 0f) 0f else delta / max, max)
}

/**
 * Grey mirrored columns across the deck, of a made-up but steady shape, with
 * the skeletons' highlight sweeping through them — reads as "a waveform is
 * coming" where a flat line read as silence.
 */
private fun DrawScope.drawWaveSkeleton(centre: Float, half: Float, sweep: Float) {
    val brush = skeletonBrush(size.width, sweep)
    val column = 2.dp.toPx()
    val step = 4.dp.toPx()
    val corner = CornerRadius(column / 2f)
    var index = 0
    var x = 0f
    while (x < size.width) {
        val shape = 0.22f + 0.5f * abs(sin(index * 0.37f) * cos(index * 0.113f))
        val extent = half * shape
        drawRoundRect(brush, topLeft = Offset(x, centre - extent), size = Size(column, extent * 2f), cornerRadius = corner)
        x += step
        index++
    }
}

/** One mirrored column of a waveform layer. */
private fun DrawScope.bar(x: Float, width: Float, centre: Float, extent: Float, color: Color) {
    if (extent <= 0.3f) return
    drawRect(color, topLeft = Offset(x, centre - extent), size = Size(width, extent * 2f))
}

/** [curve] read at [at] 0..1, linearly between its samples. */
private fun sample(curve: FloatArray, at: Float): Float {
    if (curve.isEmpty()) return 1f
    val position = at * (curve.size - 1)
    val index = position.toInt().coerceIn(0, curve.size - 1)
    val next = (index + 1).coerceAtMost(curve.size - 1)
    return curve[index] + (curve[next] - curve[index]) * (position - index)
}

private fun formatDeckDuration(ms: Long): String {
    if (ms <= 0L) return ""
    val seconds = ms / 1000
    return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}

private class Camelot(val code: String, val color: Color)

/** Pitch classes as the analyzer spells them, sharps and flats both. */
private val PitchClasses = mapOf(
    "C" to 0, "C♯" to 1, "D♭" to 1, "D" to 2, "D♯" to 3, "E♭" to 3, "E" to 4, "F" to 5,
    "F♯" to 6, "G♭" to 6, "G" to 7, "G♯" to 8, "A♭" to 8, "A" to 9, "A♯" to 10, "B♭" to 10, "B" to 11,
)

/** Camelot wheel numbers by pitch class: major keys are the B ring, minor keys the A ring. */
private val MajorCamelot = intArrayOf(8, 3, 10, 5, 12, 7, 2, 9, 4, 11, 6, 1)
private val MinorCamelot = intArrayOf(5, 12, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10)

/** The wheel's hue for each number, 1 through 12. */
private val CamelotHues = floatArrayOf(165f, 135f, 100f, 55f, 30f, 10f, 345f, 310f, 280f, 245f, 215f, 190f)

/** "F minor" → 4A, tinted the way DJ software colours its key wheel; null for a key it cannot read. */
private fun camelotOf(key: String): Camelot? {
    val parts = key.trim().replace('#', '♯').replace('b', '♭').split(' ')
    if (parts.size != 2) return null
    val pitch = PitchClasses[parts[0].replaceFirstChar { it.uppercase() }] ?: return null
    val minor = when (parts[1].lowercase(Locale.ROOT)) {
        "minor" -> true
        "major" -> false
        else -> return null
    }
    val number = if (minor) MinorCamelot[pitch] else MajorCamelot[pitch]
    val hue = CamelotHues[number - 1]
    val color = if (minor) Color.hsv(hue, 0.32f, 0.93f) else Color.hsv(hue, 0.62f, 0.9f)
    return Camelot("$number${if (minor) "A" else "B"}", color)
}

/**
 * Whether the mix popup has been asked for. Set by tapping the "Mixing" label
 * under the scrubber, or "Automix overview" in the player's menu, and cleared
 * on dismiss. One player per process, so one flag.
 */
object MixViewRequest {
    var open by mutableStateOf(false)
}

/** How long the popup waits on a first plan before saying there is nothing to show. */
private const val PREVIEW_WAIT_MS = 2_500L

/**
 * Shows [MixViewPopup] while [MixViewRequest] asks for it: the blend in flight
 * if there is one, otherwise the next transition as planned. Stays up past the
 * end of a blend, on its last frame, until dismissed — a blend can be over in
 * a few seconds, and the popup closing on its own under a reader is worse.
 *
 * Opened by hand between blends, it asks the host for the plan and shows a
 * skeleton until the first one lands; a track still being analysed keeps its
 * skeleton in the plan, so what is missing reads as work in progress.
 *
 * Collects everything itself, so a blend's waveforms arriving recompose this
 * and not the player it is mounted in.
 */
@Composable
internal fun MixViewOverlay(hazeState: HazeState) {
    val blend by PlayerSettings.smartMixView.collectAsStateWithLifecycle()
    val preview by PlayerSettings.smartMixPreview.collectAsStateWithLifecycle()
    val manualPlacement by PlayerSettings.manualMixPlaced.collectAsStateWithLifecycle()
    var held by remember { mutableStateOf<MixTransitionView?>(null) }
    // Whether [held] is a blend's: once one has been on screen its last frame
    // stays, rather than the popup jumping to the plan for the pair after it.
    var heldBlend by remember { mutableStateOf(false) }
    val open = MixViewRequest.open
    val currentBlend = blend
    val currentPreview = preview
    LaunchedEffect(open) { PlayerSettings.setMixViewOpen(open) }
    DisposableEffect(Unit) { onDispose { PlayerSettings.setMixViewOpen(false) } }
    LaunchedEffect(currentBlend, currentPreview, open) {
        when {
            currentBlend != null -> {
                held = currentBlend
                heldBlend = true
            }
            !open -> {
                // Kept through the close animation, then let go.
                delay(240)
                held = null
                heldBlend = false
            }
            heldBlend -> Unit
            currentPreview != null -> held = currentPreview
        }
    }
    // Nothing to show after all: no next track, a party, a video — anything
    // that plans no transition. Said, rather than a skeleton left up forever.
    val unavailable = stringResource(Res.string.automix_overview_unavailable)
    LaunchedEffect(open, held == null) {
        if (!open || held != null) return@LaunchedEffect
        delay(PREVIEW_WAIT_MS)
        if (MixViewRequest.open && held == null) {
            MixViewRequest.open = false
            PlayerPlatform.host.showMessage(unavailable)
        }
    }
    PlayerBackHandler(enabled = open) { MixViewRequest.open = false }
    if (!open && held == null) return
    MixViewPopup(
        view = held,
        visible = open,
        live = currentBlend != null,
        hazeState = hazeState,
        onDismiss = { MixViewRequest.open = false },
        manualPlacement = manualPlacement,
        onSetPlacement = { seconds -> PlayerSettings.setManualMixPosition(seconds) },
        onResetPlacement = { PlayerSettings.resetManualMixPosition() },
        onSetLength = { bars -> PlayerSettings.setManualMixLength(bars) },
        onSetCue = { seconds -> PlayerSettings.setManualMixCue(seconds) },
        onSetCurve = { curve -> PlayerSettings.setManualMixCurve(curve) },
    )
}
