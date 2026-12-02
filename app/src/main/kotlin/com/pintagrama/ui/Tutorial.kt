package com.pintagrama.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Remembers whether the person has already seen the welcome tutorial. Stored privately in the app. */
class TutorialSeen(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

    var seen: Boolean
        get() = prefs.getBoolean("tutorial_seen", false)
        set(value) = prefs.edit().putBoolean("tutorial_seen", value).apply()
}

private class Page(val icon: ImageVector, val title: String, val lines: List<String>)

// The wording follows the labels on screen: «Nueva», «Escribir / Elegir / Dibujar», «Más», «Audio a partitura»...
private val PAGES = listOf(
    Page(
        Icons.Default.Home, "Bienvenido a Pintagrama",
        listOf(
            "Escribe partituras tocando la pantalla, escúchalas y compártelas.",
            "También puedes convertir música grabada en una partitura que luego corriges a mano.",
            "Este recorrido dura un par de minutos. Puedes verlo otra vez desde el menú ⋮ de la pantalla principal («Ayuda y tutorial»).",
        ),
    ),
    Page(
        Icons.Default.Add, "Tus partituras",
        listOf(
            "La pantalla principal guarda todas tus partituras. Pulsa «Nueva» para empezar una: eliges instrumento, compás y tonalidad.",
            "Pulsa una partitura para abrirla. El menú ⋮ de cada una permite duplicarla o eliminarla.",
            "En el menú ⋮ de arriba puedes importar archivos MusicXML y hacer una copia de seguridad de todo.",
        ),
    ),
    Page(
        Icons.Default.Create, "Escribir notas",
        listOf(
            "Abajo eliges cómo trabajar: «Escribir» (tocas el pentagrama y aparece la nota), «Elegir» (seleccionas notas para cambiarlas) y «Dibujar» (dibujas la nota con el dedo o un lápiz).",
            "Antes de escribir, elige la duración (negra, corchea…) en la barra de abajo. «Acorde» añade varias notas a la vez.",
            "Con una nota seleccionada puedes subirla, bajarla, ponerle ♯ ♭ ♮, ligarla o borrarla. ¿Te has equivocado? Usa deshacer arriba.",
        ),
    ),
    Page(
        Icons.Default.Add, "Varias voces a la vez",
        listOf(
            "Encima del teclado de notas verás «Voz 1». Pulsa «＋ Añadir voz» para escribir una segunda melodía en el mismo pentagrama.",
            "Cada voz tiene su color y la elegida es la que recibe tus notas: toca su número para cambiar de voz, o toca una nota de otra voz para escribir en ella.",
            "Las plicas de la voz 1 van hacia arriba y las de la voz 2 hacia abajo. Los silencios de una voz vacía salen difuminados: tócalos para escribir ahí. El PDF sale en negro y sin esos silencios.",
        ),
    ),
    Page(
        Icons.Default.PlayArrow, "Escuchar",
        listOf(
            "Pulsa ▶ para oír la partitura. Si has seleccionado una nota o un compás, empieza desde ahí; si no, desde el principio.",
            "«Desde el inicio» (aparece cuando hay algo seleccionado) la reproduce entera.",
            "Mientras suena, en el modo «Elegir» toca otro compás y la música salta a él.",
        ),
    ),
    Page(
        Icons.Default.Settings, "Instrumentos, claves y tablatura",
        listOf(
            "«Más» abre los ajustes: título, compás, tonalidad, tempo y los instrumentos de la partitura.",
            "Cada pentagrama tiene su instrumento y su clave: cámbiala cuando quieras en «Instrumentos» (Sol, Fa, las cuatro de Do, Fa en 3.ª, Sol y Fa con 8 y percusión). Los instrumentos transpositores se escriben en su propia tonalidad.",
            "Las guitarras, el bajo y el ukelele pueden mostrar tablatura. Elige la afinación y si quieres pentagrama, tablatura o los dos.",
        ),
    ),
    Page(
        Icons.Default.Info, "De audio a partitura",
        listOf(
            "«Audio a partitura» transcribe tu voz o un instrumento desde el micrófono o desde un archivo.",
            "Para canciones completas, «Separar canción» (menú ⋮) usa un programa que ejecutas en tu ordenador: reconoce los instrumentos y escribe un pentagrama para cada uno. El README de tools/separation-server explica cómo arrancarlo.",
            "El resultado es siempre un borrador: se abre en el editor para que lo corrijas. Usa solo música sobre la que tengas derechos.",
        ),
    ),
    Page(
        Icons.Default.Share, "Guardar y compartir",
        listOf(
            "En «Más → Exportar y guardar» puedes sacar la partitura en PDF para imprimir, en MusicXML para otros programas o en MIDI para reproducirla en otros sitios.",
            "Todo se guarda solo en tu móvil mientras escribes. Haz copias de seguridad de vez en cuando desde la pantalla principal.",
            "¡Eso es todo! Pulsa «Empezar» y crea tu primera partitura.",
        ),
    ),
)

/** A full-screen guided tour with one idea per page: simple enough for someone opening the app for the first time. */
@Composable
fun TutorialScreen(onClose: () -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val page = PAGES[index]
    val last = index == PAGES.lastIndex
    BackHandler { if (index > 0) index-- else onClose() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (!last) TextButton(onClick = onClose) { Text("Saltar") }
                else Spacer(Modifier.height(48.dp))
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier.size(96.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(page.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp)) }
                Spacer(Modifier.height(24.dp))
                Text(page.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                page.lines.forEach { line ->
                    Text(
                        line, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
                PAGES.indices.forEach { i ->
                    Box(
                        Modifier.padding(4.dp).size(if (i == index) 10.dp else 8.dp).background(
                            if (i == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape,
                        ),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { index-- }, enabled = index > 0, modifier = Modifier.weight(1f).height(52.dp)) { Text("Anterior") }
                Button(onClick = { if (last) onClose() else index++ }, modifier = Modifier.weight(1f).height(52.dp)) {
                    Text(if (last) "Empezar" else "Siguiente")
                }
            }
        }
    }
}
