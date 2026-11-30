// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/** A few words in the schema `tools/definitions/build.py` writes, where [Dictionary] looks for its file. */
object DictionaryFixture {
    fun install(context: Context) {
        val dir = File(context.noBackupFilesDir, "definitions").apply { mkdirs() }
        val file = File(dir, "definitions-${Dictionary.VERSION}.db")
        file.delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { d ->
            d.execSQL("CREATE TABLE meta (name TEXT PRIMARY KEY, value TEXT NOT NULL)")
            d.execSQL("CREATE TABLE word (key TEXT NOT NULL, word TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT, senses TEXT NOT NULL, PRIMARY KEY (key, word, pos))")
            d.execSQL("CREATE TABLE form (form TEXT NOT NULL, key TEXT NOT NULL, PRIMARY KEY (form, key))")
            d.execSQL("CREATE TABLE synset (id INTEGER PRIMARY KEY, definition TEXT NOT NULL, example TEXT)")
            d.execSQL("INSERT INTO meta VALUES ('schema', '1'), ('version', '${Dictionary.VERSION}')")
            val synsets = listOf(
                1 to ("sloping land beside a body of water" to "they pulled the canoe up on the bank"),
                2 to ("a financial institution that accepts deposits" to "he cashed a check at the bank"),
                3 to ("a long ridge or pile" to null),
                4 to ("a supply or stock held in reserve" to null),
                5 to ("do business with a bank" to "Where do you bank?"),
                6 to ("web-footed long-necked typically gregarious migratory aquatic birds" to null),
                7 to ("move fast by using one's feet" to "Don't run, you'll trip!"),
                8 to ("the luck that comes from finding valuable things not sought for" to null),
                9 to ("a device that takes photographs" to null),
                10 to ("frozen dessert containing cream and sugar and flavoring" to null),
                11 to ("a domestic cat" to null),
            )
            for ((id, s) in synsets) d.execSQL("INSERT INTO synset VALUES (?, ?, ?)", arrayOf(id, s.first, s.second))
            val words = listOf(
                arrayOf("bank", "bank", "n", "bæŋk", "1,2,3,4"),
                arrayOf("bank", "bank", "v", null, "5"),
                arrayOf("goose", "goose", "n", "ɡus", "6"),
                arrayOf("run", "run", "v", "ɹʌn", "7"),
                arrayOf("serendipity", "serendipity", "n", "ˌsɛɹ.ənˈdɪp.ɪ.ti", "8"),
                arrayOf("camera", "camera", "n", null, "9"),
                arrayOf("ice cream", "ice cream", "n", null, "10"),
                arrayOf("cat", "cat", "n", null, "11"),
            )
            for (w in words) d.execSQL("INSERT INTO word VALUES (?, ?, ?, ?, ?)", w)
            d.execSQL("INSERT INTO form VALUES ('geese', 'goose'), ('ran', 'run')")
        }
    }
}
