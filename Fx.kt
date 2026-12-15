package com.ranum.one

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

// Tabungan USD: beli USD dari saving likuid (bukan pengeluaran) dan jual/tarik kembali ke rupiah.
// Keuntungan dihitung dengan rata-rata kurs tertimbang. Disimpan sebagai baris Setting
// ("fx:<id>", kurs buyback "fxrate" dan riwayatnya "fxrate:<waktu>") sehingga ikut tersinkron dan tercadangkan.

class FxTx(
    val uid: String, val sell: Boolean, val date: Long,
    val idr: Long, val rate: Double, val usd: Double, val note: String
)

class FxPos(val usd: Double, val cost: Double, val realized: Double)

class FxArgs(
    val sell: Boolean, val date: LocalDate, val idr: Long,
    val rate: Double, val usd: Double, val note: String
)

private val LOC_ID = Locale("id", "ID")

// Input memakai koma sebagai pemisah desimal (titik otomatis diubah menjadi koma)
fun String.dec(): Double = this.replace(',', '.').toDoubleOrNull() ?: 0.0

fun round2(d: Double): Double = Math.round(d * 100.0) / 100.0

fun dInput(d: Double): String = String.format(LOC_ID, "%.2f", d)

fun rateInput(r: Double): String = if (Math.abs(r - Math.round(r)) < 0.005) Math.round(r).toString() else dInput(r)

fun usdFmt(d: Double): String = "US$ " + String.format(LOC_ID, "%,.2f", d)

fun rateFmt(r: Double): String =
    if (Math.abs(r - Math.round(r)) < 0.005) String.format(LOC_ID, "%,d", Math.round(r)) else String.format(LOC_ID, "%,.2f", r)

fun parseFx(sets: List<Setting>): List<FxTx> {
    val out = ArrayList<FxTx>()
    for (s in sets) {
        if (!s.k.startsWith("fx:") || s.v.isBlank()) continue
        try {
            val o = JSONObject(s.v)
            out.add(
                FxTx(
                    s.k.removePrefix("fx:"), o.getInt("s") == 1, o.getLong("d"),
                    o.getLong("i"), o.getDouble("k"), o.getDouble("u"), o.optString("n")
                )
            )
        } catch (e: Exception) {
        }
    }
    return out.sortedWith(compareBy<FxTx>({ it.date }, { it.sell }))
}

fun saveFx(
    dao: AppDao, scope: CoroutineScope, sell: Boolean, date: LocalDate,
    idr: Long, rate: Double, usd: Double, note: String
) {
    scope.launch {
        val v = JSONObject().put("s", if (sell) 1 else 0).put("d", date.toEpochDay())
            .put("i", idr).put("k", rate).put("u", usd).put("n", note).toString()
        dao.putSetting(Setting("fx:" + UUID.randomUUID().toString(), v, Stamp.next()))
    }
}

fun saveFxRate(dao: AppDao, scope: CoroutineScope, rate: Double) {
    scope.launch {
        val ts = System.currentTimeMillis()
        dao.putSetting(Setting("fxrate", rate.toString(), Stamp.next()))
        dao.putSetting(Setting("fxrate:$ts", rate.toString(), Stamp.next()))
    }
}

@Composable
fun DecField(v: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = v,
        onValueChange = { s ->
            val t = s.replace('.', ',').filter { it.isDigit() || it == ',' }
            val i = t.indexOf(',')
            onChange(if (i >= 0) t.substring(0, i + 1) + t.substring(i + 1).replace(",", "") else t)
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
    )
}

@Composable
fun FxDialog(
    sell: Boolean, balance: Double, defaultRate: Double,
    onSave: (LocalDate, Long, Double, Double, String) -> Unit, onDismiss: () -> Unit
) {
    var date by remember { mutableStateOf(LocalDate.now()) }
    var rateS by remember { mutableStateOf(if (defaultRate > 0.0) rateInput(defaultRate) else "") }
    var idrS by remember { mutableStateOf("") }
    var usdS by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    val pick = pickDate(date) { date = it }

    // Isian turunan dihitung otomatis selama belum diubah manual
    fun recalc() {
        if (manual) return
        val r = rateS.dec()
        if (r <= 0.0) return
        if (!sell) {
            val i = idrS.toLongOrNull() ?: 0L
            usdS = if (i > 0L) dInput(round2(i / r)) else ""
        } else {
            val u = usdS.dec()
            idrS = if (u > 0.0) Math.round(u * r).toString() else ""
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (sell) "Jual / tarik USD ke rupiah" else "Catat beli USD") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedButton(pick, Modifier.fillMaxWidth()) { Text("Tanggal: $date") }
                DecField(rateS, if (sell) "Kurs jual (Rp per US$)" else "Kurs beli (Rp per US$)") {
                    rateS = it
                    recalc()
                }
                Text("Terbaca: Rp" + rateFmt(rateS.dec()), style = MaterialTheme.typography.bodySmall)
                if (!sell) {
                    Field(idrS, "Rupiah yang dipakai (Rp)") {
                        idrS = it
                        manual = false
                        recalc()
                    }
                    DecField(usdS, "USD diperoleh") {
                        usdS = it
                        manual = true
                    }
                    Text(
                        "USD dihitung otomatis dari rupiah dan kurs. Ubah jika bank memberi angka berbeda. Terbaca: " + usdFmt(usdS.dec()),
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    DecField(usdS, "USD yang dijual") {
                        usdS = it
                        manual = false
                        recalc()
                    }
                    TextButton({
                        usdS = dInput(balance)
                        manual = false
                        recalc()
                    }) { Text("Jual semua (" + usdFmt(balance) + ")") }
                    Field(idrS, "Rupiah diterima (Rp)") {
                        idrS = it
                        manual = true
                    }
                    Text(
                        "Rupiah dihitung otomatis dari USD dan kurs. Ubah jika ada biaya.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Field(note, "Keterangan (opsional)", false) { note = it }
                if (err.isNotEmpty()) {
                    Text(err, color = RedInk, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton({
                val r = rateS.dec()
                val u = usdS.dec()
                val i = idrS.toLongOrNull() ?: 0L
                if (r < 1000.0) {
                    err = "Kurs tidak wajar. Isi kurs rupiah per 1 US$."
                } else if (u <= 0.0) {
                    err = "Isi jumlah USD lebih dari 0."
                } else if (i <= 0L) {
                    err = "Isi jumlah rupiah lebih dari 0."
                } else if (sell && u > balance + 0.004) {
                    err = "Melebihi saldo USD (" + usdFmt(balance) + ")."
                } else {
                    onSave(date, i, r, round2(u), note.trim())
                }
            }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Batal") } }
    )
}

@Composable
fun UsdScreen(led: Ledger, dao: AppDao, scope: CoroutineScope, hist: List<Pair<Long, Long>>) {
    val ctx = LocalContext.current
    val pos = led.fxPos()
    val realizedMap = led.fxRealizedMap()
    val saving = led.savingBefore(LocalDate.MAX)
    val ready = led.fxRate > 0.0
    val value = led.fxValue(pos)
    val costNow = Math.round(pos.cost)
    val unreal = if (ready) value - costNow else 0L
    val buys = led.fx.filter { !it.sell }
    val avg = if (pos.usd > 0.005) pos.cost / pos.usd else 0.0
    var rateS by remember(led.fxRate) { mutableStateOf(if (led.fxRate > 0.0) rateInput(led.fxRate) else "") }
    var dlg by remember { mutableStateOf(0) }
    var warnTx by remember { mutableStateOf<FxArgs?>(null) }
    var delTx by remember { mutableStateOf<FxTx?>(null) }
    var rateAsk by remember { mutableStateOf(false) }

    Panel("Ringkasan") {
        Line("Saldo USD", usdFmt(pos.usd), true)
        Line("Nilai sekarang", rp(value))
        Line("Modal (sisa)", rp(costNow))
        if (avg > 0.0) Line("Rata-rata kurs beli", "Rp" + rateFmt(avg))
        if (ready && pos.usd > 0.005) {
            LineC("Untung/rugi belum terealisasi", signed(unreal), if (unreal >= 0L) Green else RedInk)
        }
        LineC(
            "Untung/rugi terealisasi", signed(Math.round(pos.realized)),
            if (pos.realized >= 0.0) Green else RedInk
        )
        Line("Total setoran", rp(buys.sumOf { it.idr }))
        Line("Total USD dibeli", usdFmt(buys.sumOf { it.usd }))
        if (!ready) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Isi kurs buyback di bawah agar nilai dan untung rugi tampil. Sebelum itu USD dinilai sebesar modalnya.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    Panel("Kurs buyback hari ini") {
        DecField(rateS, "Kurs buyback (Rp per US$)") { rateS = it }
        Text("Terbaca: Rp" + rateFmt(rateS.dec()), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(6.dp))
        Button(
            {
                val r = rateS.dec()
                if (r < 1000.0) {
                    Toast.makeText(ctx, "Kurs tidak wajar. Isi kurs rupiah per 1 US$.", Toast.LENGTH_LONG).show()
                } else if (led.fxRate > 0.0 && Math.abs(r - led.fxRate) * 100.0 / led.fxRate > 5.0) {
                    rateAsk = true
                } else {
                    saveFxRate(dao, scope, r)
                }
            },
            Modifier.fillMaxWidth()
        ) { Text("Simpan kurs") }
    }

    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ dlg = 1 }, Modifier.weight(1f)) { Text("Catat beli") }
        OutlinedButton({ dlg = 2 }, Modifier.weight(1f), enabled = pos.usd > 0.005) { Text("Jual / tarik") }
    }

    GoldHistoryPanel(hist, false, "Riwayat kurs buyback", "Lihat grafik kurs")

    Panel("Catatan beli dan jual") {
        if (led.fx.isEmpty()) {
            Text("Belum ada catatan. Tekan Catat beli untuk menambahkan setoran USD.")
        }
        led.fx.reversed().forEachIndexed { i, t ->
            if (i > 0) HorizontalDivider(color = Pal.cur.bd)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (t.sell) "Jual" else "Beli") + " · " + LocalDate.ofEpochDay(t.date),
                        fontWeight = FontWeight.Bold
                    )
                    Text(usdFmt(t.usd) + " @ Rp" + rateFmt(t.rate), style = MaterialTheme.typography.bodySmall)
                    Text((if (t.sell) "Diterima " else "Dipakai ") + rp(t.idr), style = MaterialTheme.typography.bodySmall)
                    if (t.sell) {
                        val rz = realizedMap[t.uid]
                        if (rz != null) {
                            Text(
                                "Terealisasi " + signed(Math.round(rz)),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (rz >= 0.0) Green else RedInk
                            )
                        }
                    }
                    if (t.note.isNotBlank()) {
                        Text(t.note, style = MaterialTheme.typography.labelSmall, color = Pal.cur.mu)
                    }
                }
                TextButton({ delTx = t }) { Text("Hapus", color = RedInk) }
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    if (dlg != 0) {
        val sell = dlg == 2
        FxDialog(
            sell, pos.usd, led.fxRate,
            onSave = { d, i, r, u, n ->
                dlg = 0
                val uu = if (sell) minOf(u, pos.usd) else u
                if (!sell && i > saving) {
                    warnTx = FxArgs(false, d, i, r, uu, n)
                } else {
                    saveFx(dao, scope, sell, d, i, r, uu, n)
                }
            },
            onDismiss = { dlg = 0 }
        )
    }
    warnTx?.let { w ->
        Confirm(
            "Melebihi saldo saving",
            "Rupiah " + rp(w.idr) + " lebih besar dari saldo saving " + rp(saving) + ". Saving akan menjadi negatif. Tetap catat?",
            "Tetap catat",
            { warnTx = null; saveFx(dao, scope, w.sell, w.date, w.idr, w.rate, w.usd, w.note) },
            { warnTx = null }
        )
    }
    delTx?.let { t ->
        Confirm(
            "Hapus catatan?",
            "Catatan " + (if (t.sell) "jual " else "beli ") + usdFmt(t.usd) + " akan dihapus. Saldo USD dan saving ikut disesuaikan.",
            "Hapus",
            { delTx = null; clearKey(dao, scope, "fx:" + t.uid) },
            { delTx = null }
        )
    }
    if (rateAsk) {
        Confirm(
            "Kurs berubah besar",
            "Kurs baru Rp" + rateFmt(rateS.dec()) + " berbeda lebih dari 5% dari kurs sebelumnya Rp" + rateFmt(led.fxRate) + ". Lanjutkan menyimpan?",
            "Simpan",
            { rateAsk = false; saveFxRate(dao, scope, rateS.dec()) },
            { rateAsk = false }
        )
    }
}
