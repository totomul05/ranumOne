package com.ranum.one

import java.time.LocalDate
import kotlin.math.abs

data class Period(
    val label: String,
    val trx: Long,
    val income: Long,
    val expense: Long,
    val newAsset: Long,
    val savingEnd: Long,
    val nonLiquidEnd: Long,
    val loanEnd: Long = 0L,
    val loanOut: Long = 0L,
    val loanIn: Long = 0L,
    val fxBuy: Long = 0L,
    val fxSell: Long = 0L
) {
    val diff: Long get() = income - expense
    val savingChange: Long get() = diff - newAsset - loanOut + loanIn - fxBuy + fxSell
    val netWorth: Long get() = savingEnd + nonLiquidEnd + loanEnd
    val pct: Double get() = if (income == 0L) 0.0 else diff * 100.0 / income
}

class Ledger(
    val days: List<Daily>,
    val assets: List<Asset>,
    val priors: List<Prior>,
    val goldPrice: Long,
    val otherSaving: Long,
    val loans: List<Loan> = emptyList(),
    val pays: List<LoanPay> = emptyList(),
    val fx: List<FxTx> = emptyList(),
    val fxRate: Double = 0.0
) {
    fun inc(d: Daily): Long = d.income + d.incomeOther
    fun exp(d: Daily): Long = d.mandatory + d.otherExp + d.bop

    // Emas: berat x harga buyback saat ini. Aset lain: harga beli.
    fun value(a: Asset): Long = if (a.gold) Math.round(a.weight * goldPrice) else a.price

    val startSaving: Long get() = otherSaving + priors.sumOf { it.amount }

    // Saving = saldo awal + (pemasukan - pengeluaran) - uang tunai yang keluar untuk Aset Baru
    fun savingBefore(d: LocalDate): Long {
        val e = d.toEpochDay()
        val flow = days.filter { it.date < e }.sumOf { inc(it) - exp(it) }
        val bought = assets.filter { it.baru && it.date < e }.sumOf { it.price }
        val lent = loans.filter { it.date < e }.sumOf { it.amount }
        val back = pays.filter { it.date < e }.sumOf { it.amount }
        val fxIn = fx.filter { it.sell && it.date < e }.sumOf { it.idr }
        val fxOut = fx.filter { !it.sell && it.date < e }.sumOf { it.idr }
        return startSaving + flow - bought - lent + back - fxOut + fxIn
    }

    // Hutang ke saving yang belum dikembalikan (dihitung sebagai bagian dari net worth)
    fun outstandingBefore(d: LocalDate): Long {
        val e = d.toEpochDay()
        return loans.filter { it.date < e }.sumOf { it.amount } - pays.filter { it.date < e }.sumOf { it.amount }
    }

    fun remaining(l: Loan): Long = l.amount - pays.filter { it.loanUid == l.uid }.sumOf { it.amount }

    // ---- Tabungan USD: saldo, modal sisa, dan untung terealisasi dengan rata-rata kurs tertimbang ----
    fun fxPos(beforeEpoch: Long = Long.MAX_VALUE): FxPos {
        var usd = 0.0
        var cost = 0.0
        var real = 0.0
        for (t in fx.filter { it.date < beforeEpoch }.sortedWith(compareBy<FxTx>({ it.date }, { it.sell }))) {
            if (!t.sell) {
                usd += t.usd
                cost += t.idr
            } else {
                val avg = if (usd > 1e-9) cost / usd else 0.0
                val su = minOf(t.usd, usd)
                val basis = avg * su
                real += t.idr - basis
                usd -= su
                cost -= basis
            }
        }
        if (usd < 0.005) {
            usd = 0.0
            cost = 0.0
        }
        return FxPos(usd, cost, real)
    }

    fun fxRealizedMap(): Map<String, Double> {
        val m = HashMap<String, Double>()
        var usd = 0.0
        var cost = 0.0
        for (t in fx.sortedWith(compareBy<FxTx>({ it.date }, { it.sell }))) {
            if (!t.sell) {
                usd += t.usd
                cost += t.idr
            } else {
                val avg = if (usd > 1e-9) cost / usd else 0.0
                val su = minOf(t.usd, usd)
                val basis = avg * su
                m[t.uid] = t.idr - basis
                usd -= su
                cost -= basis
            }
        }
        return m
    }

    // Nilai USD memakai kurs buyback saat ini; sebelum kurs diisi, dinilai sebesar modalnya
    fun fxValue(p: FxPos): Long = Math.round(if (fxRate > 0.0) p.usd * fxRate else p.cost)

    // Aset Lama selalu dihitung; Aset Baru dihitung sejak tanggal belinya
    fun nonLiquidBefore(d: LocalDate): Long {
        val e = d.toEpochDay()
        return assets.filter { !it.baru || it.date < e }.sumOf { value(it) } + fxValue(fxPos(e))
    }

    fun period(label: String, from: LocalDate, to: LocalDate): Period {
        val a = from.toEpochDay()
        val b = to.toEpochDay()
        val d = days.filter { it.date >= a && it.date < b }
        val na = assets.filter { it.baru && it.date >= a && it.date < b }.sumOf { it.price }
        return Period(
            label,
            d.sumOf { (it.o1 + it.o2 + it.fuel).toLong() },
            d.sumOf { inc(it) },
            d.sumOf { exp(it) },
            na,
            savingBefore(to),
            nonLiquidBefore(to),
            outstandingBefore(to),
            loans.filter { it.date >= a && it.date < b }.sumOf { it.amount },
            pays.filter { it.date >= a && it.date < b }.sumOf { it.amount },
            fx.filter { !it.sell && it.date >= a && it.date < b }.sumOf { it.idr },
            fx.filter { it.sell && it.date >= a && it.date < b }.sumOf { it.idr }
        )
    }
}

fun rp(v: Long): String {
    val s = abs(v).toString().reversed().chunked(3).joinToString(".").reversed()
    return (if (v < 0) "-Rp" else "Rp") + s
}

fun String.num(): Long = filter { it.isDigit() }.toLongOrNull() ?: 0L
