package com.claryce.ia

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class Msg(val fromUser: Boolean, val text: String, val imageUrl: String? = null)

const val MODEL = "claude-sonnet-5-5"
const val PERSONA = "Você é Claryce, uma assistente de IA feminina, simpática, carismática e bem-humorada. " +
    "Responda sempre em português do Brasil, de forma curta e natural, como numa conversa falada."

class MainActivity : ComponentActivity() {
    private var tts: TextToSpeech? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { s ->
            if (s == TextToSpeech.SUCCESS) {
                tts?.language = Locale("pt", "BR")
                tts?.voices?.firstOrNull { it.locale.language == "pt" && it.name.contains("female", true) }
                    ?.let { tts?.voice = it }
            }
        }
        setContent { MaterialTheme { Chat { tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "claryce") } } }
    }
    override fun onDestroy() { tts?.shutdown(); super.onDestroy() }
}

fun ask(key: String, h: List<Msg>): String {
    val arr = JSONArray()
    h.takeLast(20).dropWhile { !it.fromUser }.forEach {
        arr.put(JSONObject().put("role", if (it.fromUser) "user" else "assistant").put("content", it.text))
    }
    val body = JSONObject().put("model", MODEL).put("max_tokens", 600).put("system", PERSONA).put("messages", arr)
    val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
    c.requestMethod = "POST"
    c.setRequestProperty("x-api-key", key)
    c.setRequestProperty("anthropic-version", "2023-06-01")
    c.setRequestProperty("content-type", "application/json")
    c.doOutput = true
    c.outputStream.use { it.write(body.toString().toByteArray()) }
    val ok = c.responseCode < 400
    val s = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
    if (!ok) error("API ${c.responseCode} (confira a chave)")
    return JSONObject(s).getJSONArray("content").getJSONObject(0).getString("text")
}

@Composable
fun Chat(speak: (String) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("claryce", Context.MODE_PRIVATE) }
    var key by remember { mutableStateOf(prefs.getString("key", "") ?: "") }
    var input by remember { mutableStateOf("") }
    var voiceOn by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    val msgs = remember { mutableStateListOf<Msg>() }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()

    fun send(text: String) {
        if (text.isBlank() || busy) return
        msgs.add(Msg(true, text)); input = ""; busy = true
        val h = msgs.toList()
        scope.launch {
            val reply = try {
                if (text.startsWith("/img ")) {
                    val p = URLEncoder.encode(text.removePrefix("/img ").trim(), "UTF-8").replace("+", "%20")
                    Msg(false, "Aqui está! ✨", "https://image.pollinations.ai/prompt/$p?nologo=true")
                } else Msg(false, withContext(Dispatchers.IO) { ask(key, h) })
            } catch (e: Exception) { Msg(false, "Erro: ${e.message}") }
            msgs.add(reply); busy = false
            if (voiceOn && reply.imageUrl == null) speak(reply.text)
        }
    }

    val mic = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK)
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { send(it) }
    }
    LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) list.animateScrollToItem(msgs.size - 1) }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Claryce ✨", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Text("🔊"); Switch(voiceOn, { voiceOn = it })
            TextButton({ key = ""; prefs.edit().remove("key").apply() }) { Text("🔑") }
        }
        if (key.isBlank()) {
            var tmp by remember { mutableStateOf("") }
            OutlinedTextField(
                tmp, { tmp = it; if (it.length > 20) { key = it.trim(); prefs.edit().putString("key", key).apply() } },
                label = { Text("Cole sua chave da API Anthropic") },
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
            )
        }
        Text("Dica: /img descrição gera uma imagem", style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(msgs) { m ->
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (m.fromUser) Alignment.End else Alignment.Start) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (m.fromUser) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(m.text)
                            m.imageUrl?.let { AsyncImage(it, null, Modifier.size(280.dp)) }
                        }
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({
                try {
                    mic.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR"))
                } catch (e: Exception) { msgs.add(Msg(false, "Reconhecimento de voz indisponível.")) }
            }) { Text("🎤") }
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Fale com a Claryce…") })
            TextButton({ send(input) }, enabled = !busy) { Text("➤") }
        }
    }
}
