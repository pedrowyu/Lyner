package com.music.bitchord.ui.screens

import android.content.Intent
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.souls.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun SoulsScreen(contentPadding: PaddingValues, initialName: String, incoming: SoulsInvite?,
    onInviteHandled: () -> Unit, onPlay: (List<Song>, Int) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initialName) }
    var server by remember { mutableStateOf("") }
    var pasted by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf<SoulsInvite?>(null) }
    var consent by remember { mutableStateOf(false) }
    var members by remember { mutableStateOf(emptyList<SoulsMember>()) }
    var selected by remember { mutableStateOf<SoulsMember?>(null) }
    var view by remember { mutableStateOf<JSONObject?>(null) }
    var story by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf<JSONObject?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try { action() } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Erro no Souls" }
            finally { busy = false }
        }
    }
    LaunchedEffect(Unit) {
        try { members = SoulsClient.members(context) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message }
    }
    LaunchedEffect(incoming) {
        incoming?.let {
            invite = it; server = it.origin; consent = false; selected = null; view = null; onInviteHandled()
        }
    }
    LaunchedEffect(selected) {
        val member = selected ?: return@LaunchedEffect
        while (true) {
            if (!busy && draft == null) {
                try {
                    val result = SoulsClient.get(member)
                    if (selected == member && !busy && draft == null) view = result
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (selected == member) error = e.message }
            }
            delay(4000)
        }
    }
    val lavender = Color(0xFFD8B4FE)
    Column(Modifier.fillMaxSize().background(Color(0xFF100A18)).padding(contentPadding)
        .verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("souls.", color = lavender, fontSize = 48.sp, fontWeight = FontWeight.Black)
        error?.let { Text(it, color = Color(0xFFFDA4AF)) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val member = selected
        if (member == null) {
            Text("Duas almas. Uma frequência.", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("Compare seus gostos musicais com um convite privado.", color = lavender)
            OutlinedTextField(name, { name = it.take(30) }, label = { Text("Seu nome") }, singleLine = true, enabled = !busy)
            OutlinedTextField(server, { server = it; consent = false; invite = null }, label = { Text("Servidor Souls (HTTPS)") }, singleLine = true, enabled = !busy)
            OutlinedTextField(pasted, { pasted = it }, label = { Text("Link de convite") }, enabled = !busy)
            TextButton(enabled = !busy, onClick = {
                val parsed = SoulsLinks.parse(pasted)
                if (parsed == null) error = "Link inválido" else { invite = parsed; server = parsed.origin; consent = false }
            }) { Text("Abrir convite") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = consent, onCheckedChange = { consent = it }, enabled = !busy)
                Text("Autorizo enviar meu perfil musical agregado ao servidor indicado e compartilhar o resultado e a playlist. Sem datas ou horários.", color = Color.White, modifier = Modifier.weight(1f))
            }
            Button(enabled = !busy && consent && name.isNotBlank() && SoulsLinks.origin(server) != null, onClick = {
                run {
                    val created = SoulsClient.create(context, SoulsLinks.origin(server) ?: error("Servidor inválido"), name, invite)
                    members = SoulsClient.members(context)
                    selected = created; view = null; story = 0; consent = false; invite = null
                }
            }) { Text(if (invite == null) "Criar meu Souls" else "Aceitar convite") }
            if (members.isNotEmpty()) Text("Meus Souls", color = Color.White, fontSize = 22.sp)
            members.forEach { item ->
                OutlinedButton(enabled = !busy, onClick = { selected = item; view = null; story = 0; error = null }) { Text("Souls " + item.id.take(8)) }
            }
        } else {
            TextButton(enabled = !busy, onClick = { selected = null; view = null; draft = null; error = null }) { Text("Meus Souls") }
            val current = view
            val match = current?.optJSONObject("match")
            val playlist = current?.optJSONObject("playlist")
            if (current == null) Text("Carregando…", color = Color.White)
            else if (match == null) {
                Text("Esperando a outra pessoa", color = Color.White, fontSize = 25.sp)
                Text("Convite de uso único, válido por 24 horas.", color = lavender)
                if (member.invite.isNotBlank()) Button(onClick = {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, SoulsLinks.url(member)), "Compartilhar Souls"))
                }) { Text("Compartilhar convite") }
            } else if (story < 4) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    repeat(4) { i -> Box(Modifier.weight(1f).height(3.dp).background(if (i <= story) lavender else Color.DarkGray)) }
                }
                Column(Modifier.fillMaxWidth().heightIn(min = 320.dp).clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF26143A)).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    when (story) {
                        0 -> {
                            var target by remember { mutableStateOf(0) }
                            LaunchedEffect(match.optInt("percent")) { target = match.optInt("percent") }
                            val value by animateIntAsState(target, tween(1000), label = "soulsPercent")
                            Text("Na mesma frequência", color = lavender, fontSize = 20.sp)
                            Text("$value%", color = Color.White, fontSize = 76.sp, fontWeight = FontWeight.Black)
                            Text("Compatibilidade musical", color = lavender)
                        }
                        1, 2 -> {
                            val item = match.optJSONObject(if (story == 1) "song" else "artist")
                            Text(if (story == 1) "A música que une vocês" else "O artista que conecta vocês", color = lavender, fontSize = 21.sp)
                            Spacer(Modifier.height(24.dp))
                            Text(item?.optString(if (story == 1) "title" else "name") ?: "Nenhum em comum", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            if (story == 1 && item != null) Text(item.optString("artist"), color = lavender)
                        }
                        else -> {
                            Text("Nosso Souls.", color = lavender, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            Text(match.optInt("percent").toString() + "% de conexão", color = Color.White, fontSize = 28.sp)
                            Text("Uma playlist. Dois gostos.", color = lavender)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { if (story > 0) story-- else story = 4 }) { Text("Voltar") }
                    Button(onClick = { story++ }) { Text(if (story == 3) "Abrir playlist" else "Avançar") }
                }
            } else if (playlist != null) {
                Text(playlist.optString("title"), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text(playlist.optString("description"), color = lavender)
                Row {
                    Button(onClick = { val songs = SoulsClient.songs(playlist); if (songs.isNotEmpty()) onPlay(songs, 0) }) { Text("Reproduzir") }
                    TextButton(onClick = { story = 0 }) { Text("Ver stories") }
                }
                val editing = draft
                if (editing == null) {
                    TextButton(onClick = { draft = JSONObject(playlist.toString()) }) { Text("Editar playlist") }
                    val songs = SoulsClient.songs(playlist)
                    songs.forEachIndexed { i, song ->
                        TextButton(onClick = { onPlay(songs, i) }) {
                            Column { Text(song.title, color = Color.White); Text(song.artist, color = lavender) }
                        }
                    }
                } else {
                    OutlinedTextField(editing.optString("title"), { draft = JSONObject(editing.toString()).put("title", it.take(70)) }, label = { Text("Nome") }, enabled = !busy)
                    OutlinedTextField(editing.optString("description"), { draft = JSONObject(editing.toString()).put("description", it.take(240)) }, label = { Text("Descrição") }, enabled = !busy)
                    val rows = editing.optJSONArray("tracks") ?: JSONArray()
                    fun reorder(from: Int, to: Int?) {
                        val items = (0 until rows.length()).map { rows.getJSONObject(it) }.toMutableList()
                        val item = items.removeAt(from)
                        if (to != null) items.add(to, item)
                        draft = JSONObject(editing.toString()).put("tracks", JSONArray(items))
                    }
                    for (i in 0 until rows.length()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(rows.getJSONObject(i).optString("title"), modifier = Modifier.weight(1f), color = Color.White)
                            TextButton(enabled = !busy && i > 0, onClick = { reorder(i, i - 1) }) { Text("↑") }
                            TextButton(enabled = !busy && i + 1 < rows.length(), onClick = { reorder(i, i + 1) }) { Text("↓") }
                            TextButton(enabled = !busy, onClick = { reorder(i, null) }) { Text("×") }
                        }
                    }
                    Row {
                        Button(enabled = !busy && editing.optString("title").isNotBlank(), onClick = { run { view = SoulsClient.edit(member, editing); draft = null } }) { Text("Salvar") }
                        TextButton(enabled = !busy, onClick = { draft = null }) { Text("Cancelar") }
                    }
                }
            }
            TextButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("Excluir conexão") }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("Excluir Souls?") }, text = { Text("A conexão e a playlist serão excluídas para os dois.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; selected?.let { member ->
            run { SoulsClient.leave(context, member); members = SoulsClient.members(context); selected = null; view = null }
        } }) { Text("Excluir") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } })
}
