package dev.watchart.tv

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun GitHubSettings(delivery: RatingsDelivery) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var code by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf(delivery.access.connected) }
    fun runTask(task: suspend () -> String) {
        if (job != null) return
        note = "Подключение…"
        job = scope.launch {
            try {
                note = RatingsDelivery.locked(task)
            } catch (e: CancellationException) {
                note = "Вход отменён"
                throw e
            } catch (e: GitHubFailure) {
                note = e.reason
            } catch (_: Exception) {
                note = "Не удалось проверить базу. Повторите позже."
            } finally {
                connected = delivery.access.connected
                code = ""
                job = null
            }
        }
    }
    Text(if (delivery.preview) "БАЗА РЕЙТИНГОВ · ТЕСТ" else "БАЗА РЕЙТИНГОВ", color = Mint, fontSize = 15.sp)
    Text(if (connected) "GitHub · $DATABASE_REPO · " + (delivery.version ?: "Нет снимка")
         else "Войдите через GitHub для автоматического обновления базы.", color = Muted, fontSize = 16.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (connected) {
            Action("Проверить") { runTask { delivery.sync() } }
            if (delivery.previous != null) Action("Откатить") { runTask { delivery.rollback() } }
            Action("Отключить GitHub") {
                runTask { delivery.access.disconnect(); "Вход на этом устройстве сброшен" }
            }
        } else Action("Подключить GitHub") {
            runTask {
                delivery.access.login { withContext(Dispatchers.Main) { code = it } }
                withContext(Dispatchers.Main) { code = ""; note = "Проверяем обновления…" }
                delivery.sync()
            }
        }
    }
    Text("Information courtesy of IMDb (https://www.imdb.com). Used with permission.", color = Muted, fontSize = 14.sp)
    if (note.isNotEmpty()) Text(note, color = White, fontSize = 15.sp)
    if (code.isNotEmpty()) Dialog(onDismissRequest = { job?.cancel() }) {
        val cancel = remember { FocusRequester() }
        Column(Modifier.background(Panel, Shape).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Вход в GitHub", color = White, fontSize = 23.sp)
            Image(painterResource(R.drawable.github_device), "QR-код входа в GitHub", Modifier.size(164.dp))
            Text("github.com/login/device", color = Muted, fontSize = 16.sp)
            Text("Откройте ссылку на телефоне и введите код", color = White, fontSize = 15.sp)
            Text(code, color = Mint, fontSize = 32.sp, letterSpacing = 3.sp)
            Action("Отмена", Modifier.focusRequester(cancel)) { job?.cancel() }
        }
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }
}

@Composable
internal fun labDelivery(): RatingsDelivery? {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        if (context.packageName == "dev.watchart.tv.pluginlab") RatingsDelivery(context) else null
    }
}
