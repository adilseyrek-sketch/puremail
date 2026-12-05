@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.puremail.langName
import app.puremail.mail.TranslationService

/** Auswahl einer Sprache aus allen von ML Kit unterstützten Sprachen. */
@Composable
fun LanguageDropdown(label: String, selected: String?, onSelect: (String) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    val langs = remember { TranslationService.supportedLanguages().sortedBy { langName(it) } }
    Box {
        OutlinedButton(onClick = { menuOpen = true }) {
            Text(if (selected == null) label else label + ": " + langName(selected))
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            for (l in langs) {
                DropdownMenuItem(text = { Text(langName(l)) }, onClick = {
                    menuOpen = false
                    onSelect(l)
                })
            }
        }
    }
}
