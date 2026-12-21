package com.aurora.music

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

// A ramificação de versão deve corresponder ao código do APK distribuído.
private const val REPOSITORY_URL = "https://github.com/valornulonull-beep/AURORA-Music"
private const val SOURCE_URL = "https://github.com/valornulonull-beep/AURORA-Music/archive/refs/heads/beta/0.6.7-spotify-import-fix.zip"

@Composable
internal fun OpenSourceDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var page by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val documents = listOf(
        "LICENSE_NOTICE.md" to "Aviso de licença",
        "LICENSE" to "GNU GPL versão 3",
        "THIRD_PARTY_NOTICES.md" to "Avisos de terceiros",
        "licenses/GPL-2.0-or-later.txt" to "GPL 2.0 ou posterior",
        "licenses/Apache-2.0.txt" to "Apache 2.0",
        "licenses/MIT.txt" to "MIT",
        "licenses/MPL-2.0.txt" to "MPL 2.0",
        "licenses/BSD-3-Clause.txt" to "BSD 3 cláusulas"
    )
    val scrollState = key(page) { rememberScrollState() }
    val selected = documents.firstOrNull { it.first == page }
    val content = remember(page) {
        if (page == null) null else try {
            context.assets.open("opensource/$page").bufferedReader().use { it.readText() }
        } catch (_: java.io.IOException) { "Não foi possível abrir este documento." }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(selected?.second ?: "Código aberto") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (page == null) {
                    Text("AURORA Music · 0.6.7-beta")
                    Text("O código próprio do projeto é disponibilizado sob a GNU GPL versão 3 ou posterior. Você pode usar, modificar e redistribuir conforme os termos da licença. Componentes de terceiros mantêm suas licenças.")
                    OutlinedButton(onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL)))
                        } catch (_: ActivityNotFoundException) {
                            message = "Nenhum navegador disponível para abrir o GitHub."
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Baixar código no GitHub") }
                    TextButton(onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPOSITORY_URL)))
                        } catch (_: ActivityNotFoundException) {
                            message = "Nenhum navegador disponível para abrir o GitHub."
                        }
                    }) { Text("Abrir repositório no GitHub") }
                    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("Licenças e avisos", style = MaterialTheme.typography.titleSmall)
                    documents.forEach { (file, label) ->
                        TextButton(onClick = { page = file }) { Text(label) }
                    }
                } else {
                    SelectionContainer { Text(content.orEmpty(), style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (page == null) onDismiss() else page = null }) {
                Text(if (page == null) "Fechar" else "Voltar")
            }
        }
    )
}
