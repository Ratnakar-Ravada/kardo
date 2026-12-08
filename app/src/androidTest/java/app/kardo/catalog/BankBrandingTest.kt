package app.kardo.catalog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BankBrandingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun everyBundledIdentityHasADecodableSmallLogoAndSource() {
        val source = context.assets.open("banks.json").bufferedReader().use { it.readText() }
        val banks = JSONObject(source).getJSONArray("banks")
        assertTrue(banks.length() >= 20)
        for (position in 0 until banks.length()) {
            val item = banks.getJSONObject(position)
            val brand = checkNotNull(BankBranding.resolve(context, item.getString("name")))
            val logo = checkNotNull(BankBranding.logo(context, brand))
            assertTrue(brand.sourceUrl.startsWith("https://"))
            assertTrue(brand.fontNote.isNotBlank())
            assertTrue(logo.width in 1..480 && logo.height in 1..520)
        }
    }

    @Test
    fun familiarBankAliasesResolveWithoutChangingCustomLabels() {
        assertEquals("Citibank", BankBranding.resolve(context, "Citi")?.name)
        assertEquals("State Bank of India", BankBranding.resolve(context, "SBI")?.name)
        assertEquals("SBI Card", BankBranding.resolve(context, "SBI Cards")?.name)
        assertNotNull(BankBranding.resolve(context, "hdfc bank"))
        assertNull(BankBranding.resolve(context, "My custom local bank"))
    }
}
