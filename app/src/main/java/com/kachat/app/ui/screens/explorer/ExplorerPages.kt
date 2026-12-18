package com.kachat.app.ui.screens.explorer

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Numbers
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.SouthWest
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.explorer.ExplorerAddress
import com.kachat.app.services.explorer.ExplorerApi
import com.kachat.app.services.explorer.ExplorerBlock
import com.kachat.app.services.explorer.ExplorerFailure
import com.kachat.app.services.explorer.ExplorerIO
import com.kachat.app.services.explorer.ExplorerRoute
import com.kachat.app.services.explorer.ExplorerTopAddresses
import com.kachat.app.services.explorer.ExplorerTransaction
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.ui.components.PageCycleBar
import com.kachat.app.ui.screens.ContactAvatar
import com.kachat.app.ui.screens.IosToasts
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.SheetBarBackButton
import com.kachat.app.ui.screens.ToolbarGlassGroup
import com.kachat.app.ui.screens.ToolbarIconButton
import com.kachat.app.ui.screens.rememberQrBitmapPainter
import com.kachat.app.ui.screens.tokens.TokenIcon
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// MARK: - Pages

/** Each route's page (iOS `ExplorerPage`). */
@Composable
internal fun ExplorerPage(
    viewModel: ExplorerViewModel,
    route: ExplorerRoute,
    cacheKey: String,
    onBack: () -> Unit,
    open: (ExplorerRoute) -> Unit,
) {
    when (route) {
        is ExplorerRoute.Transaction -> ExplorerLoader(
            viewModel, cacheKey, stringResource(R.string.transaction), onBack, share = route.id,
            load = { viewModel.api.transaction(route.id) },
        ) { tx: ExplorerTransaction -> ExplorerTransactionView(viewModel, tx, onBack, open) }
        is ExplorerRoute.Block -> ExplorerLoader(
            viewModel, cacheKey, stringResource(R.string.ex_block), onBack, share = route.hash,
            load = { viewModel.api.block(route.hash) },
        ) { block: ExplorerBlock -> ExplorerBlockView(viewModel, block, onBack, open) }
        is ExplorerRoute.Address -> ExplorerLoader(
            viewModel, cacheKey, stringResource(R.string.address), onBack, share = route.address,
            load = { viewModel.api.address(route.address) },
        ) { info: ExplorerAddress -> ExplorerAddressView(viewModel, info, onBack, open) }
        is ExplorerRoute.Chart -> ExplorerChartScreen(viewModel, route.metric, onBack)
        ExplorerRoute.TopAddresses -> ExplorerLoader(
            viewModel, cacheKey, stringResource(R.string.ex56_top_addresses), onBack, share = null,
            load = { viewModel.api.topAddresses() },
        ) { list: ExplorerTopAddresses -> ExplorerTopAddressesView(list, onBack, open) }
    }
}

/** The 1,000 addresses holding the most Kaspa, from kaspa.stream's ranking (iOS 47463893 `ExplorerTopAddressesView`,
 *  owner 2026-12-14). A tap opens the address. */
@Composable
private fun ExplorerTopAddressesView(list: ExplorerTopAddresses, onBack: () -> Unit, open: (ExplorerRoute) -> Unit) {
    ExplorerPageScaffold(stringResource(R.string.ex56_top_addresses), onBack, share = null) {
        explorerCardRows("top", list.rows, dividerStart = 62.dp) { row ->
            val colors = LocalAppColors.current
            Row(
                Modifier.fillMaxWidth().explorerRow { open(ExplorerRoute.Address(row.address)) }.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "${row.rank}", color = colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = Tabular,
                    maxLines = 1, modifier = Modifier.widthIn(min = 36.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ExplorerMonoText(row.address, middle = true, color = colors.textPrimary)
                    Text(
                        "${ExplorerFormat.grouped(row.kas)} KAS", color = colors.textPrimary, fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold, style = Tabular, maxLines = 1,
                    )
                }
                ExplorerChevron()
            }
        }
        list.updated?.let { updated ->
            item(key = "top-footer") {
                // verbatim on iOS too: kaspa.stream's name and the time, in the phone's own date format
                val stamp = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                    .format(java.util.Date(updated))
                Text(
                    "Ranked by kaspa.stream, $stamp.",
                    color = LocalAppColors.current.textSecondary, fontSize = 13.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(bottom = SECTION_GAP),
                )
            }
        }
    }
}

/** A pushed page's bar: back, the title centred, and Share when the page has something to share. */
@Composable
internal fun ExplorerPageBar(title: String, onBack: () -> Unit, share: String? = null) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    Box(
        Modifier
            .fillMaxWidth()
            .background(colors.background)
            .statusBarsPadding()
            .height(56.dp)
            .padding(horizontal = 16.dp),
    ) {
        SheetBarBackButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart))
        Text(
            title,
            color = colors.textPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 60.dp),
        )
        if (share != null) {
            Box(Modifier.align(Alignment.CenterEnd)) {
                ToolbarGlassGroup {
                    ToolbarIconButton(Icons.Filled.IosShare, stringResource(R.string.ex_share), onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, share)
                        context.startActivity(Intent.createChooser(send, null))
                    })
                }
            }
        }
    }
}

/** What a failed load says. */
@Composable
private fun failureText(error: Throwable): String = when (error) {
    is ExplorerFailure.NotFound -> stringResource(R.string.ex_failure_not_found)
    is ExplorerFailure.Server -> stringResource(R.string.ex_failure_server, error.code)
    is ExplorerFailure.BadAnswer -> stringResource(R.string.ex_failure_bad_answer)
    else -> stringResource(R.string.ex_unreachable)
}

/**
 * Loads a page's data from kaspa.stream, with a spinner, and the error and Try Again if it fails
 * (iOS `ExplorerLoader`). What loaded is kept by [cacheKey] while the page is open, so it comes back
 * as it was from a page opened on top of it.
 */
@Suppress("UNCHECKED_CAST")
@Composable
private fun <T : Any> ExplorerLoader(
    viewModel: ExplorerViewModel,
    cacheKey: String,
    title: String,
    onBack: () -> Unit,
    share: String?,
    load: suspend () -> T,
    content: @Composable (T) -> Unit,
) {
    val colors = LocalAppColors.current
    val value = viewModel.pages[cacheKey] as? T
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(cacheKey, attempt) {
        if (viewModel.pages[cacheKey] != null) return@LaunchedEffect
        failure = null
        try {
            viewModel.pages[cacheKey] = load()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        }
    }
    val error = failure
    when {
        value != null -> content(value)
        else -> Scaffold(
            containerColor = colors.background,
            contentWindowInsets = WindowInsets(0),
            topBar = { ExplorerPageBar(title, onBack, share) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).padding(bottom = LocalDockInset.current), contentAlignment = Alignment.Center) {
                if (error != null) {
                    Column(
                        Modifier.padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(Icons.Filled.SearchOff, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(42.dp))
                        Text(failureText(error), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(KaspaTeal)
                                .clickable { attempt++ }
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                        ) {
                            // text on the accent is black (iOS 1c54aa68, audit 2026-12-10-2)
                            Text(stringResource(R.string.try_again), color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    IosActivityIndicator()
                }
            }
        }
    }
}

/**
 * A loaded page: its bar over a lazy list (audit 2026-11-27 Smoothness S6, iOS L8's lazy stacks).
 * A block's transactions, a transaction's inputs and outputs and an address's history are rows
 * of their own ([explorerCardRows]), so a block with hundreds of transactions or an address after
 * several Load Mores composes only what is on screen. Sections sit 16 dp apart, as the column's
 * spacing had them.
 */
@Composable
private fun ExplorerPageScaffold(
    title: String,
    onBack: () -> Unit,
    share: String?,
    content: LazyListScope.() -> Unit,
) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        contentWindowInsets = WindowInsets(0),
        topBar = { ExplorerPageBar(title, onBack, share) },
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding),
            // Each section carries its 16 dp of spacing below it (explorerSection), so the last
            // one's comes off the bottom inset.
            contentPadding = PaddingValues(top = 6.dp, bottom = (LocalDockInset.current + 28.dp - SECTION_GAP).coerceAtLeast(0.dp)),
            content = content,
        )
    }
}

private val SECTION_GAP = 16.dp

/** One section of a page, [SECTION_GAP] above the next. */
private fun LazyListScope.explorerSection(
    key: Any,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    spacing: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    item(key = key) {
        Column(
            Modifier.fillMaxWidth().padding(bottom = SECTION_GAP),
            horizontalAlignment = horizontalAlignment,
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
    }
}

/**
 * [items] as the rows of one card, each its own list item: the first carries the card's top
 * corners, the last its bottom corners and the section gap, and every row after the first its
 * hairline indented [dividerStart]. Keyed by position: these lists only ever grow at the end, and
 * a position can never repeat as an id from a node could.
 */
private fun <T> LazyListScope.explorerCardRows(
    keyPrefix: String,
    items: List<T>,
    dividerStart: Dp,
    row: @Composable (T) -> Unit,
) {
    itemsIndexed(items, key = { index, _ -> "$keyPrefix|$index" }, contentType = { _, _ -> keyPrefix }) { index, item ->
        val first = index == 0
        val last = index == items.lastIndex
        val top = if (first) 16.dp else 0.dp
        val bottom = if (last) 16.dp else 0.dp
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .padding(bottom = if (last) SECTION_GAP else 0.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
                .background(LocalAppColors.current.surface),
        ) {
            if (!first) ExplorerDivider(dividerStart)
            row(item)
        }
    }
}

/** The live KAS price, read where it is drawn - not at a page's root, where each stats change
 *  recomposed the whole page (audit 2026-11-27 S6). The Explorer's own once its network numbers
 *  have loaded, else the app's saved USD price under a day old, else null ("–", never $0.00);
 *  a price landing redraws it (iOS 46bde0ad, audit 2026-12-01-3 R6). */
@Composable
private fun rememberExplorerPrice(viewModel: ExplorerViewModel): Double? {
    val stats by viewModel.live.stats.collectAsState()
    // read so the line redraws when the app saves a price
    val savedRevision by viewModel.savedPriceRevision.collectAsState()
    val explorerPrice = stats?.priceUSD ?: 0.0
    if (explorerPrice > 0) return explorerPrice
    return remember(savedRevision) { viewModel.savedUsdPrice() }
}

// MARK: Transaction

@Composable
private fun ExplorerTransactionView(viewModel: ExplorerViewModel, tx: ExplorerTransaction, onBack: () -> Unit, open: (ExplorerRoute) -> Unit) {
    val own by viewModel.ownAddress.collectAsState()
    var showPayload by rememberSaveable { mutableStateOf(false) }
    /** The payload shown as text, when it reads as text (iOS 47463893, owner 2026-12-14). */
    var payloadDecoded by rememberSaveable { mutableStateOf(false) }
    val decodedPayload = remember(tx.payloadHex) { ExplorerFormat.payloadText(tx.payloadHex) }
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptics()
    val copied = stringResource(R.string.ab_copied)
    val fromTitle = stringResource(R.string.from)
    val toTitle = stringResource(R.string.to)
    ExplorerPageScaffold(stringResource(R.string.transaction), onBack = onBack, share = tx.id) {
        // hero
        explorerSection("hero") {
            val colors = LocalAppColors.current
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExplorerKindBadge(tx.kind, 58.dp)
                Text(stringResource(tx.kind.title), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                KachatFitText(
                    ExplorerFormat.amountLine(tx),
                    color = colors.textPrimary,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = Rounded,
                    minScale = 0.5f,
                )
                val moved = tx.movedAmount
                if (tx.tokenUnits == null && moved != null) {
                    Text(ExplorerFormat.usd(moved, rememberExplorerPrice(viewModel)), color = colors.textSecondary, fontSize = 15.sp)
                }
                Box(Modifier.padding(top = 2.dp)) {
                    ExplorerStatusPill(tx.confirmations, tx.isInMempool, tx.isAccepted)
                }
            }
        }
        // what it is
        explorerSection("what") {
            val colors = LocalAppColors.current
            ExplorerCard(Modifier.padding(horizontal = 16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Info, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                        Text(stringResource(tx.kind.explanation), color = colors.textPrimary, fontSize = 15.sp)
                    }
                    if (tx.isNotAccepted) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.Block, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                            Text(
                                stringResource(if (tx.kind == ExplorerTxKind.COINBASE) R.string.ex_not_accepted_reward else R.string.ex_not_accepted_moved),
                                color = colors.textSecondary,
                                fontSize = 15.sp,
                            )
                        }
                    }
                    tx.decoded?.let { decoded ->
                        Text(
                            decoded,
                            color = colors.textPrimary,
                            fontSize = 16.sp,
                            fontFamily = if (tx.kind == ExplorerTxKind.KAPOST) null else FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(KaspaTeal.copy(alpha = 0.12f))
                                .padding(12.dp),
                        )
                    }
                }
            }
        }
        // details
        explorerSection("details") {
            ExplorerCard(Modifier.padding(horizontal = 16.dp)) {
                ExplorerDetailRow(stringResource(R.string.ex_transaction_id)) { ExplorerCopyValue(tx.id) }
                ExplorerDivider(14.dp)
                tx.blockHash?.let { block ->
                    ExplorerDetailRow(stringResource(R.string.ex_block), Modifier.explorerRow { open(ExplorerRoute.Block(block)) }, chevron = true) {
                        ExplorerMonoText(block, middle = true)
                    }
                    ExplorerDivider(14.dp)
                }
                ExplorerDetailRow(stringResource(R.string.shell54_time)) { ExplorerValueText(ExplorerFormat.dateTime(tx.time)) }
                ExplorerDivider(14.dp)
                ExplorerDetailRow(stringResource(R.string.network_fee)) { ExplorerValueText(tx.fee?.let { ExplorerFormat.kas(it) } ?: "–") }
                ExplorerDivider(14.dp)
                ExplorerDetailRow(stringResource(R.string.ex_mass)) { ExplorerValueText(ExplorerFormat.grouped(tx.mass)) }
            }
        }
        if (tx.inputs.isNotEmpty()) ioRows("in", fromTitle, tx.inputs, tx, own, marksChange = false, open = open)
        ioRows("out", toTitle, tx.outputs, tx, own, marksChange = true, open = open)
        if (tx.payloadHex.isNotEmpty()) {
            explorerSection("payload") {
                val colors = LocalAppColors.current
                ExplorerCard(Modifier.padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth().clickable { showPayload = !showPayload },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(stringResource(R.string.ex_payload), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.ex_bytes, tx.payloadHex.length / 2), color = colors.textSecondary, fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp).rotate(if (showPayload) 180f else 0f),
                            )
                        }
                        AnimatedVisibility(showPayload) {
                            val showsText = payloadDecoded && decodedPayload != null
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SelectionContainer {
                                    Text(
                                        if (showsText) decodedPayload.orEmpty() else tx.payloadHex,
                                        color = if (showsText) colors.textPrimary else colors.textSecondary,
                                        fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Row(
                                        Modifier.clickable {
                                            clipboard.setText(AnnotatedString(if (showsText) decodedPayload.orEmpty() else tx.payloadHex))
                                            haptic(IosHaptic.SUCCESS)
                                            IosToasts.show(copied)
                                        },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(15.dp))
                                        Text(
                                            stringResource(if (showsText) R.string.ex56_copy_text else R.string.ex_copy_payload),
                                            color = KaspaTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    // the bytes as text, when they are text (a K message is sealed: only its prefix reads)
                                    if (decodedPayload != null) {
                                        Row(
                                            Modifier.clickable { payloadDecoded = !payloadDecoded },
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                if (payloadDecoded) Icons.Filled.Numbers else Icons.AutoMirrored.Filled.Notes,
                                                contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(15.dp),
                                            )
                                            Text(
                                                stringResource(if (payloadDecoded) R.string.ex56_show_hex else R.string.ex56_decode),
                                                color = KaspaTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A transaction's inputs or outputs: the section title, then one list row per input or output. */
private fun LazyListScope.ioRows(
    keyPrefix: String,
    title: String,
    items: List<ExplorerIO>,
    tx: ExplorerTransaction,
    own: String?,
    marksChange: Boolean,
    open: (ExplorerRoute) -> Unit,
) {
    item(key = "$keyPrefix|title") { ExplorerSectionTitle(title, Modifier.padding(bottom = 8.dp)) }
    explorerCardRows(keyPrefix, items, dividerStart = 60.dp) { io ->
        if (io.address.isEmpty()) {
            // not known (read off the node) or no address (a script): nothing to open
            ExplorerUnknownIORow(
                label = stringResource(if (marksChange) R.string.ex_output_n else R.string.ex_input_n, io.index),
                amount = if (marksChange) io.amount else null,
            )
        } else {
            ExplorerAddressRow(
                address = io.address,
                amount = io.amount,
                isYou = own != null && io.address.equals(own, ignoreCase = true),
                isChange = marksChange && io.index > 0 && io.address == tx.inputs.firstOrNull()?.address,
                modifier = Modifier.explorerRow { open(ExplorerRoute.Address(io.address)) },
            )
        }
    }
}

// MARK: Block

private enum class BlockPage { TRANSACTIONS, PARENTS, CHILDREN }

@Composable
private fun ExplorerBlockView(viewModel: ExplorerViewModel, block: ExplorerBlock, onBack: () -> Unit, open: (ExplorerRoute) -> Unit) {
    var page by rememberSaveable { mutableStateOf(BlockPage.TRANSACTIONS) }
    val titles = listOf(
        stringResource(R.string.transactions) + " · ${block.transactionIds.size}",
        stringResource(R.string.ex_parents) + " · ${block.parents.size}",
        stringResource(R.string.ex_children) + " · ${block.children.size}",
    )
    val noneText = stringResource(if (page == BlockPage.CHILDREN) R.string.ex_no_children else R.string.ex_no_parents)
    val agoText = ExplorerFormat.ago(LocalContext.current, block.time, System.currentTimeMillis())
    ExplorerPageScaffold(stringResource(R.string.ex_block), onBack = onBack, share = block.id) {
        explorerSection("hero", horizontalAlignment = Alignment.CenterHorizontally, spacing = 8.dp) {
            val colors = LocalAppColors.current
            Box(Modifier.size(58.dp).clip(RoundedCornerShape(16.dp)).background(KaspaTeal), contentAlignment = Alignment.Center) {
                // black on the accent, in Light and Dark (iOS 1c54aa68, audit 2026-12-10-6 UI3)
                Icon(ExplorerSymbols.CubeFill, contentDescription = null, tint = Color.Black, modifier = Modifier.size(30.dp))
            }
            Text(ExplorerFormat.grouped(block.blueScore), color = colors.textPrimary, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, fontFamily = Rounded, style = Tabular)
            Text(stringResource(R.string.ex_blue_score), color = colors.textSecondary, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExplorerPill(
                    stringResource(if (block.isChainBlock) R.string.ex_chain_block else R.string.ex_merged_block),
                    if (block.isChainBlock) Icons.Filled.Link else Icons.Filled.MergeType,
                    if (block.isChainBlock) KaspaTeal else colors.textSecondary,
                )
                ExplorerPill(agoText, Icons.Filled.Schedule, colors.textSecondary)
            }
        }
        explorerSection("details") {
            ExplorerCard(Modifier.padding(horizontal = 16.dp)) {
                ExplorerDetailRow(stringResource(R.string.ex_block_hash)) { ExplorerCopyValue(block.id) }
                ExplorerDivider(14.dp)
                ExplorerDetailRow(stringResource(R.string.ex_daa_score)) { ExplorerValueText(ExplorerFormat.grouped(block.daaScore)) }
                ExplorerDivider(14.dp)
                ExplorerDetailRow(stringResource(R.string.shell54_time)) { ExplorerValueText(ExplorerFormat.dateTime(block.time)) }
                ExplorerDivider(14.dp)
                ExplorerDetailRow(stringResource(R.string.ex_merge_set)) {
                    ExplorerValueText(stringResource(R.string.ex_merge_set_value, block.mergeSetBlues, block.mergeSetReds))
                }
                ExplorerDivider(14.dp)
                ExplorerDetailRow(stringResource(R.string.ex_difficulty)) { ExplorerValueText(ExplorerFormat.difficulty(block.difficulty)) }
            }
        }
        explorerSection("pages") {
            PageCycleBar(
                titles = titles,
                selectedIndex = page.ordinal,
                onSelect = { page = BlockPage.entries[it] },
            )
        }
        when (page) {
            BlockPage.TRANSACTIONS -> explorerCardRows("tx", block.transactions, dividerStart = 62.dp) { tx ->
                ExplorerTransactionRow(tx, Modifier.explorerRow { open(ExplorerRoute.Transaction(tx.id)) }, showsAge = false)
            }
            BlockPage.PARENTS, BlockPage.CHILDREN -> {
                val hashes = if (page == BlockPage.PARENTS) block.parents else block.children
                if (hashes.isEmpty()) {
                    explorerSection("none-${page.name}") {
                        Text(
                            noneText,
                            color = LocalAppColors.current.textSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(top = 8.dp),
                        )
                    }
                } else {
                    explorerCardRows(page.name, hashes, dividerStart = 52.dp) { hash ->
                        Row(
                            Modifier.fillMaxWidth().explorerRow { open(ExplorerRoute.Block(hash)) }.padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(ExplorerSymbols.Cube, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
                            ExplorerMonoText(hash, middle = true, modifier = Modifier.weight(1f))
                            ExplorerChevron()
                        }
                    }
                }
            }
        }
    }
}

// MARK: Address

/** Whether an address shows its public key (iOS ad71d70b `ExplorerKeyExposureTag`). */
internal enum class KeyExposure {
    CHECKING, REGULAR, HIDDEN, EXPOSED_BY_SPEND,
    /** A contract whose script checks no signature: no key exists, whatever a spend shows (iOS a8f412e1). */
    KEYLESS,
    UNKNOWN,
}

/** How many more pages of history the key-exposure check reads before it gives up (iOS `maxPages`). */
private const val KEY_EXPOSURE_MAX_PAGES = 25

/**
 * Whether an address shows its public key or is quantum resistant (iOS ad71d70b, owner
 * 2026-11-30): a small tag under the address on its Explorer page, no explanation.
 * - a regular (P2PK) address IS its public key: Public Key Exposed from the start;
 * - a script-hash (P2SH, e.g. K's KIP-22 quantum addresses) hides its script and key behind a hash
 *   until it SENDS something out: an input spending from it puts them on chain for good.
 *   Receiving, however often, reveals nothing.
 * The P2SH answer walks the history for a spend (a few pages at most, then "Couldn't Check" rather
 * than a guess).
 * - a contract with no key at all (no signature check in its script: the invite pot, owner
 *   2026-12-09, iOS a8f412e1) shows nothing breakable when spent: Quantum Resistant, spent or not.
 */
@Composable
private fun ExplorerKeyExposureTag(viewModel: ExplorerViewModel, address: String, loaded: List<ExplorerTransaction>, nextPageBefore: Long?) {
    val colors = LocalAppColors.current
    var exposure by remember(address) { mutableStateOf(KeyExposure.CHECKING) }
    LaunchedEffect(address) {
        val result = checkKeyExposure(viewModel, address, loaded, nextPageBefore)
        // a page left (or another address opened) mid-walk: its answer isn't this one's (iOS 5d9bb760)
        if (isActive) exposure = result
    }
    val (title, icon, color) = when (exposure) {
        KeyExposure.CHECKING -> Triple(stringResource(R.string.ex_checking_exposure), Icons.Filled.Shield, colors.textSecondary)
        KeyExposure.REGULAR -> Triple(stringResource(R.string.ex_public_key_exposed), Icons.Filled.LockOpen, colors.danger)
        KeyExposure.EXPOSED_BY_SPEND -> Triple(stringResource(R.string.ex_public_key_exposed), Icons.Filled.LockOpen, colors.warning)
        KeyExposure.HIDDEN, KeyExposure.KEYLESS -> Triple(stringResource(R.string.ex_quantum_resistant), Icons.Filled.VerifiedUser, colors.success)
        KeyExposure.UNKNOWN -> Triple(stringResource(R.string.ex_couldnt_check), Icons.AutoMirrored.Filled.HelpOutline, colors.textSecondary)
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
        Text(title, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

private suspend fun checkKeyExposure(viewModel: ExplorerViewModel, address: String, loaded: List<ExplorerTransaction>, next: Long?): KeyExposure {
    val script = runCatching { com.kachat.app.util.KaspaAddress.getScriptPublicKey(address) }.getOrNull()?.lowercase()
        ?: return KeyExposure.UNKNOWN
    return keyExposureFor(script, address, loaded, next) { before -> viewModel.api.addressPage(address, before) }
}

/**
 * What the key-exposure walk found per address while K runs, so coming back to an address page
 * doesn't walk its history again (iOS 5d9bb760, audit 2026-12-01 L15). A spend is for good;
 * "never spent" is kept 10 minutes (and the newest page is still checked); Couldn't Check isn't kept.
 */
internal object KeyExposureMemory {
    private class Kept(val exposure: KeyExposure, val at: Long)
    private val kept = java.util.concurrent.ConcurrentHashMap<String, Kept>()
    const val HIDDEN_KEPT_FOR_MS = 600_000L

    fun remember(address: String, exposure: KeyExposure, now: Long) {
        kept[address] = Kept(exposure, now)
    }

    fun recall(address: String, now: Long): KeyExposure? {
        val k = kept[address] ?: return null
        return k.exposure.takeIf { it == KeyExposure.EXPOSED_BY_SPEND || it == KeyExposure.KEYLESS || now - k.at < HIDDEN_KEPT_FOR_MS }
    }

    fun clear() = kept.clear()
}

/**
 * The check behind the Explorer's key-exposure tag (iOS ad71d70b `check`): [script] is the
 * address's script public key, [page] reads the history page before a cursor (throws when it
 * can't). Any spend counts, accepted or not: a transaction in a block shows its scripts either way.
 */
internal suspend fun keyExposureFor(
    script: String,
    address: String,
    loaded: List<ExplorerTransaction>,
    next: Long?,
    now: () -> Long = System::currentTimeMillis,
    page: suspend (Long) -> Pair<List<ExplorerTransaction>, Long?>,
): KeyExposure {
    // a script hash: OP_BLAKE2B <32 bytes> OP_EQUAL; anything else names its key
    val isScriptHash = script.length == 70 && script.startsWith("aa20") && script.endsWith("87")
    if (!isScriptHash) return KeyExposure.REGULAR
    val lowered = address.lowercase()
    // What the spend shows decides: a contract with no signature check has no key to expose (iOS a8f412e1).
    fun spend(txs: List<ExplorerTransaction>): KeyExposure? {
        for (tx in txs) {
            val input = tx.inputs.firstOrNull { it.address.lowercase() == lowered } ?: continue
            val sig = input.signatureScript
            if (sig != null && KeyExposureScript.revealsKey(sig) == false) return KeyExposure.KEYLESS
            return KeyExposure.EXPOSED_BY_SPEND
        }
        return null
    }
    // An input kaspa.stream left unresolved (no address) could be this address's spend, so "never
    // spent" can't be said (iOS 5d9bb760, audit 2026-12-01 L14).
    fun unresolved(txs: List<ExplorerTransaction>) = txs.any { tx -> tx.inputs.any { it.address.isEmpty() } }
    spend(loaded)?.let { found ->
        KeyExposureMemory.remember(lowered, found, now())
        return found
    }
    KeyExposureMemory.recall(lowered, now())?.let { return it }
    var sawUnresolved = unresolved(loaded)
    var cursor = next
    var pages = 0
    while (cursor != null) {
        if (pages >= KEY_EXPOSURE_MAX_PAGES) return KeyExposure.UNKNOWN
        val (txs, following) = try {
            page(cursor)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return KeyExposure.UNKNOWN
        }
        spend(txs)?.let { found ->
            KeyExposureMemory.remember(lowered, found, now())
            return found
        }
        if (unresolved(txs)) sawUnresolved = true
        cursor = following
        pages += 1
    }
    if (!currentCoroutineContext().isActive || sawUnresolved) return KeyExposure.UNKNOWN
    KeyExposureMemory.remember(lowered, KeyExposure.HIDDEN, now())
    return KeyExposure.HIDDEN
}

/** Reading a script-hash spend's contract for the key-exposure tag (iOS a8f412e1 `revealsKey`). */
internal object KeyExposureScript {
    // OpCheckMultiSigECDSA, OpCheckSigECDSA, OpCheckSig, OpCheckSigVerify, OpCheckMultiSig, OpCheckMultiSigVerify
    private val SIGNATURE_CHECKS = setOf(0xa9, 0xab, 0xac, 0xad, 0xae, 0xaf)

    /**
     * Whether a script-hash spend's contract (its signature script's last push) checks a signature, so has a key
     * in play. Null when the script can't be read. Pushes are stepped over, so key or hash bytes never read as opcodes.
     */
    fun revealsKey(signatureScriptHex: String): Boolean? {
        val bytes = hexBytes(signatureScriptHex) ?: return null
        val redeem = pushes(bytes)?.lastOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val ops = opcodes(redeem) ?: return null
        return ops.any { it in SIGNATURE_CHECKS }
    }

    private fun hexBytes(hex: String): IntArray? {
        if (hex.length % 2 != 0) return null
        return IntArray(hex.length / 2) { i ->
            val hi = Character.digit(hex[2 * i], 16)
            val lo = Character.digit(hex[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return null
            hi * 16 + lo
        }
    }

    /** The data a script pushes, in order; null if it does anything but push. */
    private fun pushes(bytes: IntArray): List<IntArray>? {
        val out = mutableListOf<IntArray>()
        var at = 0
        while (at < bytes.size) {
            val push = pushLength(bytes, at)
            if (push == null) {
                // OP_0 and small numbers push no bytes we need
                val op = bytes[at]
                if (op == 0x00 || op in 0x51..0x60 || op == 0x4f) { at += 1; continue }
                return null
            }
            val (count, header) = push
            if (at.toLong() + header + count > bytes.size) return null
            out.add(bytes.copyOfRange(at + header, at + header + count))
            at += header + count
        }
        return out
    }

    /** A script's opcodes, with what they push skipped; null if a push runs past the end. */
    private fun opcodes(bytes: IntArray): List<Int>? {
        val out = mutableListOf<Int>()
        var at = 0
        while (at < bytes.size) {
            val push = pushLength(bytes, at)
            if (push != null) {
                val (count, header) = push
                if (at.toLong() + header + count > bytes.size) return null
                at += header + count
            } else {
                out.add(bytes[at])
                at += 1
            }
        }
        return out
    }

    /** A data push at [at]: how many bytes it pushes and how long its header is. */
    private fun pushLength(bytes: IntArray, at: Int): Pair<Int, Int>? {
        val op = bytes[at]
        return when {
            op in 0x01..0x4b -> op to 1
            op == 0x4c && at + 1 < bytes.size -> bytes[at + 1] to 2
            op == 0x4d && at + 2 < bytes.size -> (bytes[at + 1] or (bytes[at + 2] shl 8)) to 3
            op == 0x4e && at + 4 < bytes.size -> {
                val n = bytes[at + 1].toLong() or (bytes[at + 2].toLong() shl 8) or (bytes[at + 3].toLong() shl 16) or (bytes[at + 4].toLong() shl 24)
                if (n > Int.MAX_VALUE) return Int.MAX_VALUE to 5
                n.toInt() to 5
            }
            else -> null
        }
    }
}

private enum class AddressPage { HISTORY, ASSETS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExplorerAddressView(viewModel: ExplorerViewModel, info: ExplorerAddress, onBack: () -> Unit, open: (ExplorerRoute) -> Unit) {
    val colors = LocalAppColors.current
    val own by viewModel.ownAddress.collectAsState()
    val isYou = own != null && info.address.equals(own, ignoreCase = true)
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.ab_copied)
    var page by rememberSaveable { mutableStateOf(AddressPage.HISTORY) }
    var showQR by remember { mutableStateOf(false) }
    // hidden in Kaspa Hub: the QR doesn't stay over the section opened (iOS 7d3fc478, audit 2026-12-08 M11)
    com.kachat.app.ui.screens.OnHubSectionLeft { showQR = false }
    // pages of history loaded after the first
    var morePages by remember { mutableStateOf<List<ExplorerTransaction>>(emptyList()) }
    var nextBefore by remember { mutableStateOf<Long?>(info.nextPageBefore) }
    var loadingMore by remember { mutableStateOf(false) }
    // Load More failed: said under the list, with Try Again (iOS 1c54aa68, audit 2026-12-10-5 L6: it failed silently)
    var loadMoreFailure by remember { mutableStateOf<Throwable?>(null) }
    // unaccepted mining rewards are left out (owner, 2026-11-25): every block merging a found block
    // carries one, and only one counts; other unaccepted transactions stay, marked
    // (iOS 01f71184 `shown`): the first page filtered once, later pages as they load, rather than
    // the whole history on every recomposition
    fun shown(txs: List<ExplorerTransaction>) = txs.filter { !(it.kind == ExplorerTxKind.COINBASE && it.isNotAccepted) }
    val firstPage = remember(info) { shown(info.transactions) }
    val history = remember(firstPage, morePages) { firstPage + morePages }

    fun loadMore() {
        val before = nextBefore ?: return
        if (loadingMore) return
        loadingMore = true
        loadMoreFailure = null
        scope.launch {
            try {
                val (txs, next) = viewModel.api.addressPage(info.address, before)
                val known = history.map { it.id }.toHashSet()
                morePages = morePages + shown(txs.filter { it.id !in known })
                nextBefore = next
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // said, with Try Again in Load More's place
                loadMoreFailure = e
            } finally {
                loadingMore = false
            }
        }
    }

    val pageTitles = listOf(stringResource(R.string.address_tab_history), stringResource(R.string.ex_assets))
    // received and sent, complete when the first page of history reaches back 30 days
    val summaryDetail = if (info.summaryCoversMonth) stringResource(R.string.ex_last_30_days)
    else stringResource(R.string.ex_newest_n, info.transactions.size)
    val ownName = viewModel.ownName()
    ExplorerPageScaffold(stringResource(R.string.address), onBack = onBack, share = info.address) {
        // hero
        explorerSection("hero", horizontalAlignment = Alignment.CenterHorizontally, spacing = 10.dp) {
            if (isYou) {
                ExplorerOwnAvatar(info.address, ownName, 72.dp)
            } else {
                ContactAvatar(imageUrl = null, fallbackText = info.username ?: "K", size = 72.dp, includeAssignedPhoto = false)
            }
            when {
                info.username != null -> Text("@${info.username}", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                isYou -> Text(com.kachat.app.services.accountString(R.string.ex_your_chatting_address), color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            // two even lines, never hyphenated
            SelectionContainer {
                Text(
                    ExplorerFormat.twoLines(info.address),
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            ExplorerKeyExposureTag(viewModel, info.address, info.transactions, info.nextPageBefore)
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ExplorerActionChip(stringResource(R.string.copy), Icons.Filled.ContentCopy) {
                    clipboard.setText(AnnotatedString(info.address))
                    haptic(IosHaptic.SUCCESS)
                    IosToasts.show(copied)
                }
                ExplorerActionChip(stringResource(R.string.qr_code), Icons.Filled.QrCode) { showQR = true }
            }
        }
        // balance: the only part of the page that reads the live price
        explorerSection("balance") {
            val price = rememberExplorerPrice(viewModel)
            ExplorerCard(Modifier.padding(horizontal = 16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.balance).uppercase(), color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    KachatFitText(ExplorerFormat.kas(info.balance), color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, fontFamily = Rounded, minScale = 0.5f)
                    Text(ExplorerFormat.usd(info.balance, price), color = colors.textSecondary, fontSize = 15.sp)
                    info.kusdtUnits?.let { units ->
                        ExplorerDivider(0.dp)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TokenIcon(WalletToken.KUSDT, size = 20.dp)
                            Text(ExplorerFormat.kusdt(units), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = Tabular)
                        }
                    }
                }
            }
        }
        explorerSection("summary") {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ExplorerStatTile(Icons.Filled.SouthWest, stringResource(R.string.payment_received), ExplorerFormat.compactKAS(info.received30d), summaryDetail, Modifier.weight(1f))
                ExplorerStatTile(Icons.Filled.NorthEast, stringResource(R.string.sent), ExplorerFormat.compactKAS(info.sent30d), summaryDetail, Modifier.weight(1f))
            }
        }
        explorerSection("pages") {
            PageCycleBar(
                titles = pageTitles,
                selectedIndex = page.ordinal,
                onSelect = { page = AddressPage.entries[it] },
            )
        }
        when (page) {
            AddressPage.HISTORY -> {
                if (history.isEmpty()) {
                    explorerSection("history-empty") {
                        ExplorerCard(Modifier.padding(horizontal = 16.dp)) {
                            Text(stringResource(R.string.ex_no_transactions), color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
                        }
                    }
                } else {
                    explorerCardRows("history", history, dividerStart = 62.dp) { tx ->
                        ExplorerTransactionRow(tx, Modifier.explorerRow { open(ExplorerRoute.Transaction(tx.id)) }, perspective = info.address)
                    }
                }
                // the transaction count, and Load More while there's older history
                explorerSection("history-more", horizontalAlignment = Alignment.CenterHorizontally, spacing = 10.dp) {
                    if (nextBefore != null) {
                        val failed = loadMoreFailure
                        if (failed != null && !loadingMore) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(stringResource(R.string.a1c54_ui_couldnt_load_more), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(failureText(failed), color = colors.textSecondary, fontSize = 12.sp, textAlign = TextAlign.Center)
                            }
                        }
                        Box(
                            Modifier
                                .padding(horizontal = 16.dp)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surface)
                                .clickable(enabled = !loadingMore) { loadMore() }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (loadingMore) IosActivityIndicator(Modifier.size(20.dp))
                            else Text(
                                stringResource(if (loadMoreFailure == null) R.string.ex_load_more else R.string.try_again),
                                color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    info.transactionCount?.let { total ->
                        Text(stringResource(R.string.ex_n_of_total, history.size, total), color = colors.textSecondary, fontSize = 12.sp)
                    }
                }
            }
            AddressPage.ASSETS -> {
                // Kaspa and kUSDT, always both: kUSDT shows at 0 too (owner, 2026-11-25)
                explorerSection("assets") {
                    val price = rememberExplorerPrice(viewModel)
                    ExplorerCard(Modifier.padding(horizontal = 16.dp)) {
                        AssetRow(
                            name = "Kaspa",
                            detail = stringResource(R.string.ex_kaspa_coin),
                            amount = ExplorerFormat.kas(info.balance),
                            value = ExplorerFormat.usd(info.balance, price),
                        ) {
                            Image(painterResource(R.drawable.ic_kaspa_logo), contentDescription = null, modifier = Modifier.size(36.dp))
                        }
                        ExplorerDivider(62.dp)
                        // a lookup that failed is "–", never 0 or $0.00 (iOS 7d3fc478, audit 2026-12-08 L18)
                        val units = info.kusdtUnits
                        AssetRow(
                            name = "kUSDT",
                            detail = stringResource(R.string.ex_kusdt_coin),
                            amount = units?.let { ExplorerFormat.kusdt(it) } ?: "–",
                            value = units?.let { ExplorerFormat.usdValue(it / 1_000_000.0) } ?: "–",
                        ) {
                            TokenIcon(WalletToken.KUSDT, size = 36.dp)
                        }
                    }
                }
            }
        }
    }

    if (showQR) {
        ModalBottomSheet(
            onDismissRequest = { showQR = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.background,
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Text(stringResource(R.string.address), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                // an edge, so the white card shows on Light's white page (iOS 1c54aa68, audit 2026-12-10-6 L10)
                Box(
                    Modifier.clip(RoundedCornerShape(18.dp)).background(Color.White)
                        .border(1.dp, com.kachat.app.ui.theme.KPalette.hairline, RoundedCornerShape(18.dp)).padding(14.dp)
                ) {
                    Image(rememberQrBitmapPainter(info.address), contentDescription = null, modifier = Modifier.size(220.dp))
                }
                Text(
                    info.address,
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 28.dp),
                )
            }
        }
    }
}

/** One asset the address holds: its logo, name, amount and dollar value. */
@Composable
private fun AssetRow(name: String, detail: String, amount: String, value: String, icon: @Composable () -> Unit) {
    val colors = LocalAppColors.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = colors.textSecondary, fontSize = 12.sp)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            KachatFitText(amount, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, minScale = 0.7f)
            Text(value, color = colors.textSecondary, fontSize = 12.sp, style = Tabular)
        }
    }
}

// MARK: - Rows

@Composable
internal fun ExplorerBlockRow(block: ExplorerBlock, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(KaspaTeal), contentAlignment = Alignment.Center) {
            Icon(ExplorerSymbols.CubeFill, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(ExplorerFormat.grouped(block.blueScore), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = Tabular)
            ExplorerMonoText(block.id, middle = true)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val count = block.transactionIds.size
            Text(
                if (count == 1) stringResource(R.string.ex_one_transaction) else stringResource(R.string.ex_n_transactions, count),
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            ExplorerAgoText(block.time)
        }
    }
}

/**
 * A transaction's row: its kind, id and amount. On an address page ([perspective]) the amount is
 * what the transaction did to that address, in (+) or out (-): its outputs to it less its inputs
 * from it (audit 2026-11-25 C4). One the network didn't accept is dimmed, its amount struck through.
 */
@Composable
internal fun ExplorerTransactionRow(
    tx: ExplorerTransaction,
    modifier: Modifier = Modifier,
    showsAge: Boolean = true,
    perspective: String? = null,
) {
    val colors = LocalAppColors.current
    val net = perspective?.let { tx.net(it) }
    val amountText = if (perspective == null || tx.tokenUnits != null || net == null) {
        ExplorerFormat.amountLine(tx, short = true)
    } else {
        (if (net.first) "+" else "−") + ExplorerFormat.shortKAS(net.second)
    }
    val outgoing = net?.first == false
    val green = colors.success
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .alpha(if (tx.isNotAccepted) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ExplorerKindBadge(tx.kind, 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(tx.kind.title), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                if (tx.isInMempool) SmallCapsule(stringResource(R.string.token_pending), colors.warning)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ExplorerMonoText(tx.id, middle = true)
                // beside the id, so the title keeps one line
                if (tx.isNotAccepted) SmallCapsule(stringResource(R.string.ex_not_accepted), colors.textSecondary)
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                amountText,
                color = if (perspective == null || tx.isNotAccepted || outgoing) colors.textPrimary else green,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                style = Tabular,
                textDecoration = if (tx.isNotAccepted) TextDecoration.LineThrough else null,
            )
            if (showsAge) ExplorerAgoText(tx.time)
        }
    }
}

@Composable
private fun SmallCapsule(text: String, color: Color) {
    Text(
        text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** An input's or output's address and amount; "You" on your own, "Change" on one back to the sender. */
@Composable
internal fun ExplorerAddressRow(address: String, amount: Long, isYou: Boolean, isChange: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (isYou) ExplorerOwnAvatar(address, "", 34.dp)
        else ContactAvatar(imageUrl = null, fallbackText = address.takeLast(2).uppercase(), size = 34.dp, includeAssignedPhoto = false)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (isYou || isChange) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isYou) Text(stringResource(R.string.reactions_you), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    if (isChange) Text(stringResource(R.string.swap_change), color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            // never cut: the amount beside it shrinks first
            ExplorerMonoText(address, middle = true)
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.padding(start = 8.dp)) {
            KachatFitText(ExplorerFormat.kas(amount), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, minScale = 0.6f)
        }
    }
}
