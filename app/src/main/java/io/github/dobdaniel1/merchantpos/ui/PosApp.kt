package io.github.dobdaniel1.merchantpos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosApp(screen: Screen, vm: PosViewModel, debug: Boolean) {
    BackHandler(enabled = screen is Screen.Card || screen is Screen.Receipt || screen is Screen.History) { vm.back() }
    // Kept here so the scroll position survives a visit to a receipt; a fresh load starts at the top.
    val historyList = rememberLazyListState()
    LaunchedEffect(screen) {
        if (screen is Screen.History && screen.loading) historyList.scrollToItem(0)
    }
    // Lets Appium and UI Automator find each element by its test tag as a resource ID.
    Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = { Text(title(screen), Modifier.testTag("title")) },
                    navigationIcon = {
                        if (screen is Screen.History || (screen is Screen.Receipt && screen.fromHistory)) {
                            TextButton(onClick = vm::back, Modifier.testTag("nav_back")) { Text("Back") }
                        }
                    },
                    actions = {
                        if (screen is Screen.Sale) {
                            TextButton(onClick = vm::openHistory, Modifier.testTag("nav_history")) { Text("History") }
                            TextButton(onClick = vm::signOut, Modifier.testTag("nav_sign_out")) { Text("Sign out") }
                        }
                    },
                )
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (screen) {
                    is Screen.Setup -> SetupScreen(screen, vm::connect)
                    is Screen.Sale -> SaleScreen(screen, vm::press, vm::setRefund, vm::charge)
                    is Screen.Card -> CardScreen(screen, debug, vm::pay, vm::back)
                    is Screen.Processing -> ProcessingScreen(screen)
                    is Screen.Receipt -> ReceiptScreen(screen, vm::void, vm::back)
                    is Screen.History -> HistoryScreen(screen, historyList, vm::openHistory, vm::loadMore, vm::openTransaction)
                }
            }
        }
    }
}

private fun title(screen: Screen) = when (screen) {
    is Screen.Setup -> "Terminal setup"
    is Screen.Sale -> if (screen.refund) "Refund" else "Sale"
    is Screen.Card -> "Card"
    is Screen.Processing -> "Processing"
    is Screen.Receipt -> "Receipt"
    is Screen.History -> "History"
}
