package app.kardo.catalog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.util.LruCache
import org.json.JSONObject
import java.util.Locale

data class BankBrand(
    val name: String,
    val primaryColor: Int,
    val secondaryColor: Int,
    val logoAsset: String?,
    val fontAsset: String?,
    val sourceUrl: String,
    val fontNote: String,
    val logoOnWhite: Boolean,
)

/** Small reference assets are bundled in the APK. This code never performs network lookups. */
object BankBranding {
    @Volatile private var index: Map<String, BankBrand>? = null
    private val logos = object : LruCache<String, Bitmap>(1_024 * 1_024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val fonts = mutableMapOf<String, Typeface>()

    fun resolve(context: Context, bank: String): BankBrand? {
        if (bank.isBlank()) return null
        return load(context)[normalize(bank)]
    }

    fun logo(context: Context, brand: BankBrand): Bitmap? {
        val asset = brand.logoAsset ?: return null
        synchronized(logos) {
            logos.get(asset)?.let { return it }
            val bitmap = runCatching {
                context.assets.open(asset).use { BitmapFactory.decodeStream(it) }
            }.getOrNull() ?: return null
            logos.put(asset, bitmap)
            return bitmap
        }
    }

    fun typeface(context: Context, brand: BankBrand?): Typeface {
        val asset = brand?.fontAsset ?: return Typeface.create("sans-serif", Typeface.NORMAL)
        return synchronized(fonts) {
            fonts.getOrPut(asset) {
                runCatching { Typeface.createFromAsset(context.assets, asset) }
                    .getOrElse { Typeface.create("sans-serif", Typeface.NORMAL) }
            }
        }
    }

    private fun load(context: Context): Map<String, BankBrand> {
        index?.let { return it }
        return synchronized(this) {
            index?.let { return@synchronized it }
            val source = context.assets.open("banks.json").bufferedReader().use { it.readText() }
            val banks = JSONObject(source).getJSONArray("banks")
            val loaded = HashMap<String, BankBrand>(banks.length() * 3)
            for (position in 0 until banks.length()) {
                val item = banks.getJSONObject(position)
                val brand = BankBrand(
                    name = item.getString("name"),
                    primaryColor = Color.parseColor(item.getString("primaryColor")),
                    secondaryColor = Color.parseColor(item.getString("secondaryColor")),
                    logoAsset = item.optString("logoAsset").takeUnless { it.isBlank() || it == "null" },
                    fontAsset = item.optString("fontAsset").takeUnless { it.isBlank() || it == "null" },
                    sourceUrl = item.getString("sourceUrl"),
                    fontNote = item.getString("fontNote"),
                    logoOnWhite = item.optBoolean("logoOnWhite", true),
                )
                loaded[normalize(brand.name)] = brand
                val aliases = item.getJSONArray("aliases")
                for (alias in 0 until aliases.length()) loaded[normalize(aliases.getString(alias))] = brand
            }
            loaded.toMap().also { index = it }
        }
    }

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
}
