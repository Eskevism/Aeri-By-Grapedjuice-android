package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** One palette entry: a page, an action, or a saved playlist (port ui_palette.rs). */
data class PaletteEntry(
  val id: String,
  val group: String,
  val label: String,
  val detail: String = "",
  val run: () -> Unit,
)

/** How a query is found in an entry, loosest first. */
private enum class Fit(val rank: Int) { SPREAD(0), TYPO(1), CLOSE(2) }

private fun fold(c: Char): Char = when (c) {
  in 'à'..'å', 'ā', 'ă', 'ą' -> 'a'
  'ç', 'ć', 'č' -> 'c'
  'ď', 'đ' -> 'd'
  in 'è'..'ë', 'ē', 'ė', 'ę', 'ě' -> 'e'
  'ğ' -> 'g'
  in 'ì'..'ï', 'ī', 'į' -> 'i'
  'ł' -> 'l'
  'ñ', 'ń', 'ň' -> 'n'
  in 'ò'..'ö', 'ō', 'ő', 'ơ', 'ø' -> 'o'
  'ř' -> 'r'
  'ś', 'š', 'ş' -> 's'
  'ß' -> 's'
  'ť', 'ţ' -> 't'
  in 'ù'..'ü', 'ū', 'ů', 'ű', 'ư' -> 'u'
  'ý', 'ÿ' -> 'y'
  'ź', 'ż', 'ž' -> 'z'
  else -> c
}

private fun folded(text: String): String = text.lowercase().map(::fold).joinToString("")

private fun occurrences(text: List<Char>, word: List<Char>): Int {
  var n = 0
  var i = 0
  while (i + word.size <= text.size) {
    if (text.subList(i, i + word.size) == word) {
      n++
      i += word.size
    } else {
      i++
    }
  }
  return n
}

private fun Char.isAlnum() = isLetterOrDigit()

private fun initials(word: List<Char>, text: List<Char>): Boolean =
  word.size > 1 && word.all { c ->
    text.indices.any { i -> text[i] == c && (if (i == 0) true else !text[i - 1].isAlnum()) }
  }

private fun wordScore(word: List<Char>, text: List<Char>): Int? {
  var best: Int? = null
  for (start in text.indices) {
    if (text[start] != word[0]) continue
    var score = if (start == 0) 12 else 0
    var at = start
    var last: Int? = null
    var ok = true
    for (c in word) {
      val idx = text.subList(at, text.size).indexOf(c)
      if (idx < 0) { ok = false; break }
      val i = at + idx
      score += 1
      if (i == 0 || !text[i - 1].isAlnum()) score += 8
      if (last != null) {
        if (last + 1 == i) score += 6 else score -= (i - last - 1).coerceAtMost(4)
      }
      last = i
      at = i + 1
    }
    if (ok && (best == null || score > best)) best = score
  }
  return best
}

private fun swapped(word: List<Char>, w: List<Char>): Boolean {
  if (word.size != w.size) return false
  val off = word.indices.filter { word[it] != w[it] }
  return off.size == 2 && off[1] == off[0] + 1 && word[off[0]] == w[off[1]] && word[off[1]] == w[off[0]]
}

private fun oneEdit(a: List<Char>, b: List<Char>): Boolean {
  val (short, long) = if (a.size <= b.size) a to b else b to a
  var same = 0
  while (same < short.size && same < long.size && short[same] == long[same]) same++
  return when (long.size - short.size) {
    0 -> same < short.size && short.subList(same + 1, short.size) == long.subList(same + 1, long.size)
    1 -> short.subList(same, short.size) == long.subList(same + 1, long.size)
    else -> false
  }
}

private fun typoScore(word: List<Char>, text: List<Char>): Int? {
  if (word.size < 4) return null
  var start = 0
  for (i in 0..text.size) {
    val end = i == text.size || !text[i].isAlnum()
    if (end) {
      if (i > start) {
        val w = text.subList(start, i)
        if (swapped(word, w) || (minOf(w.size, word.size) >= 5 && oneEdit(word, w))) return 2 * word.size
      }
      start = i + 1
    }
  }
  return null
}

private fun fuzzyScore(query: String, text: String): Pair<Fit, Int>? {
  val t = folded(text).toList()
  val words = folded(query).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.toList() }
  if (words.isEmpty()) return Fit.CLOSE to 0
  var fit = Fit.CLOSE
  var sum = 0
  words.forEachIndexed { i, word ->
    val again = words.subList(0, i).count { it == word }
    val close = again < occurrences(t, word) || (again == 0 && initials(word, t))
    val score = wordScore(word, t)
    val thisFit: Fit
    val thisScore: Int
    if (score != null && close) {
      thisFit = Fit.CLOSE; thisScore = score
    } else if (again > 0) {
      if (score == null) return null
      thisFit = Fit.SPREAD; thisScore = score
    } else {
      val typo = typoScore(word, t)
      if (typo != null) {
        thisFit = Fit.TYPO; thisScore = typo
      } else {
        if (score == null) return null
        thisFit = Fit.SPREAD; thisScore = score
      }
    }
    if (thisFit.rank < fit.rank) fit = thisFit
    sum += thisScore
  }
  return fit to sum
}

private fun rankEntries(entries: List<PaletteEntry>, query: String): List<PaletteEntry> {
  val typed = folded(query.trim())
  val scored = entries.mapNotNull { e ->
    val m = fuzzyScore(query, "${e.label} ${e.detail}") ?: return@mapNotNull null
    var score = m.second
    val label = folded(e.label)
    if (typed.isNotEmpty() && label.startsWith(typed)) score += if (label == typed) 40 else 20
    Triple(m.first, score, e)
  }
  val sorted = scored.sortedWith(compareByDescending<Triple<Fit, Int, PaletteEntry>> { it.first.rank }.thenByDescending { it.second })
  // Groups stay together in the order of their best entry.
  val groupOrder = sorted.map { it.third.group }.distinct()
  return sorted.sortedBy { groupOrder.indexOf(it.third.group) }.map { it.third }
}

@Composable
fun CommandPaletteDialog(
  entries: List<PaletteEntry>,
  onDismiss: () -> Unit,
) {
  var query by remember { mutableStateOf("") }
  val results = remember(query, entries) { rankEntries(entries, query) }
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      shape = RoundedCornerShape(20.dp),
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 6.dp,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp)
        .testTag("command_palette"),
    ) {
      Column(modifier = Modifier.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
          )
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Cari halaman, aksi, playlist…") },
            singleLine = true,
            modifier = Modifier
              .weight(1f)
              .testTag("command_palette_field"),
          )
          IconButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("command_palette_close"),
          ) {
            Icon(Icons.Filled.Close, contentDescription = "Tutup")
          }
        }
        Spacer(Modifier.height(8.dp))
        if (results.isEmpty()) {
          Text(
            text = "Tidak ada yang cocok.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
          )
        } else {
          LazyColumn(
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.height(420.dp),
          ) {
            items(results, key = { it.id }) { entry ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 2.dp)
                  .background(
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    RoundedCornerShape(12.dp),
                  )
                  .clickable { entry.run(); onDismiss() }
                  .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector = if (entry.group == "Playlist") Icons.Filled.LibraryMusic else Icons.Filled.AutoAwesome,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = entry.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  if (entry.detail.isNotBlank()) {
                    Text(
                      text = "${entry.group} · ${entry.detail}",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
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
