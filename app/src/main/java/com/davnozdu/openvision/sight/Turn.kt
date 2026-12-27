package com.davnozdu.openvision.sight

/** The glasses note how a HEIC picture is to be turned only in its EXIF part, which Android does not look at in such files. */
object Turn {
    /** By how many degrees to the right the picture must be turned; 0 also when the file tells Android itself. */
    fun of(file: ByteArray): Int {
        if (file.size < 16 || !at(file, 4, "ftyp")) return 0
        var box = 0
        while (box + 8 <= file.size) {
            val size = int(file, box, false).toLong() and 0xFFFFFFFFL
            val length = if (size == 1L && box + 16 <= file.size) (int(file, box + 8, false).toLong() shl 32) or (int(file, box + 12, false).toLong() and 0xFFFFFFFFL) else if (size == 0L) (file.size - box).toLong() else size
            if (length < 8) return 0
            if (at(file, box + 4, "meta") && find(file, "irot", box, minOf(box + length, file.size.toLong()).toInt()) >= 0) return 0
            if (box + length > file.size) break
            box += length.toInt()
        }
        val exif = find(file, "Exif\u0000\u0000", 0, file.size)
        return if (exif < 0) 0 else when (orientation(file, exif + 6)) { 3 -> 180; 6 -> 90; 8 -> 270; else -> 0 }
    }

    /** The size in which the points lie in the file. A decoder that gives it the other way round has turned the picture itself. */
    fun size(file: ByteArray): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var from = 0
        while (true) {
            val i = find(file, "ispe", from, file.size)
            if (i < 0 || i + 16 > file.size) return best
            val w = int(file, i + 8, false); val h = int(file, i + 12, false)
            if (w in 1..20_000 && h in 1..20_000 && (best == null || w * h > best.first * best.second)) best = w to h
            from = i + 4
        }
    }

    private fun orientation(b: ByteArray, tiff: Int): Int {
        if (tiff + 8 > b.size) return 1
        val little = b[tiff] == 'I'.code.toByte()
        val list = int(b, tiff + 4, little)
        if (list < 8 || list > b.size - tiff - 2) return 1
        val count = short(b, tiff + list, little)
        for (i in 0 until count) {
            val entry = tiff + list + 2 + 12 * i
            if (entry + 12 > b.size) return 1
            if (short(b, entry, little) == 0x0112) return short(b, entry + 8, little)
        }
        return 1
    }

    private fun short(b: ByteArray, i: Int, little: Boolean): Int {
        val x = b[i].toInt() and 0xFF; val y = b[i + 1].toInt() and 0xFF
        return if (little) y shl 8 or x else x shl 8 or y
    }
    private fun int(b: ByteArray, i: Int, little: Boolean): Int {
        val x = short(b, i, little); val y = short(b, i + 2, little)
        return if (little) y shl 16 or x else x shl 16 or y
    }
    private fun at(b: ByteArray, i: Int, word: String) = i >= 0 && i + word.length <= b.size && word.indices.all { b[i + it] == word[it].code.toByte() }
    private fun find(b: ByteArray, word: String, from: Int, to: Int): Int {
        for (i in from..minOf(to, b.size) - word.length) if (at(b, i, word)) return i
        return -1
    }
}
