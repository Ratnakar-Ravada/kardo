package app.kardo.catalog

import app.kardo.vault.CardRecord
import app.kardo.vault.CardValidation
import app.kardo.vault.VaultData
import java.util.Locale

enum class CardField(val key: String, val displayLabel: String) {
    BANK("bank", "Bank"),
    PRODUCT("product", "Card product"),
    TYPE("cardType", "Card type"),
    NETWORK("network", "Network"),
    TIER("tier", "Tier");

    fun value(card: CardRecord): String = when (this) {
        BANK -> card.bank
        PRODUCT -> card.product
        TYPE -> card.cardType
        NETWORK -> card.network
        TIER -> card.tier
    }
}

data class CardSuggestions(
    val bank: String = "",
    val product: String = "",
    val cardType: String = "",
    val network: String = "",
    val tier: String = "",
) {
    override fun toString(): String = "CardSuggestions(redacted)"
}

/** Bundled suggestions only. No card number or scan is sent to a lookup service. */
object CardCatalog {
    private val signatureBoilerplate = Regex(
        "\\b(?:(?:authori[sz]ed|card ?holder(?: s)?|card ?member(?: s)?|customer|your) signature|" +
            "signature (?:panel|strip|box|of (?:the )?card ?holder))\\b",
    )
    private val banks = listOf(
        "American Express", "AU Small Finance Bank", "Axis Bank", "Bandhan Bank", "Bank of Baroda",
        "Bank of India", "Bank of Maharashtra", "Barclays", "Canara Bank", "Capital One", "Chase",
        "Citibank", "DBS Bank", "Deutsche Bank", "Federal Bank", "HDFC Bank", "HSBC", "ICICI Bank",
        "IDBI Bank", "IDFC FIRST Bank", "Indian Bank", "Indian Overseas Bank", "IndusInd Bank",
        "Jammu & Kashmir Bank", "Karnataka Bank", "Karur Vysya Bank", "Kotak Mahindra Bank",
        "Punjab National Bank", "RBL Bank", "SBI Card", "South Indian Bank", "Standard Chartered",
        "State Bank of India", "UCO Bank", "Union Bank of India", "Wells Fargo", "YES BANK",
    )
    private val networks = listOf(
        "American Express", "Diners Club", "Discover", "JCB", "Maestro", "Mastercard", "RuPay", "UnionPay", "Visa",
    )
    private val types = listOf("Charge", "Credit", "Debit", "Prepaid")
    private val tiers = listOf(
        "Basic", "Black", "Business", "Classic", "Corporate", "Elite", "Gold", "Infinite", "Platinum",
        "Premium", "Select", "Signature", "Standard", "Titanium", "World", "World Elite",
    )
    // Public card catalogs, used as text suggestions rather than issuer BIN claims.
    // https://www.hdfcbank.com/personal/pay/cards/credit-cards
    // https://www.sbicard.com/en/personal/credit-cards.page
    // https://www.icicibank.com/personal-banking/cards/credit-card
    // https://www.axisbank.com/retail/cards/credit-card
    private val products = listOf(
        "Amazon Pay ICICI Bank", "Atlas", "Coral", "Diners Club Black", "Flipkart Axis Bank", "Infinia",
        "Magnus", "Millennia", "Regalia Gold", "Rubyx", "Sapphiro", "SimplyCLICK", "SimplySAVE",
        "Swiggy HDFC Bank", "Tata Neu Infinity", "Tata Neu Plus",
    )
    private val bankAliases = mapOf(
        "HDFC Bank" to listOf("hdfc"),
        "ICICI Bank" to listOf("icici"),
        "Axis Bank" to listOf("axis bank", "axis"),
        "State Bank of India" to listOf("state bank of india"),
        "SBI Card" to listOf("sbi card", "sbicard"),
        "Kotak Mahindra Bank" to listOf("kotak"),
        "IDFC FIRST Bank" to listOf("idfc first", "idfc"),
        "Punjab National Bank" to listOf("punjab national", "pnb"),
        "Bank of Baroda" to listOf("bank of baroda", "bobcard"),
        "American Express" to listOf("american express", "amex"),
    )

    fun options(field: CardField, data: VaultData): List<String> {
        return (defaults(field) + data.cards.map(field::value) + data.customOptions[field.key].orEmpty())
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinctBy { it.lowercase(Locale.ROOT) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    private fun defaults(field: CardField): List<String> = when (field) {
            CardField.BANK -> banks
            CardField.PRODUCT -> products
            CardField.TYPE -> types
            CardField.NETWORK -> networks
            CardField.TIER -> tiers
        }

    fun addCustomOption(data: VaultData, field: CardField, value: String): VaultData {
        val normalized = value.trim()
        require(normalized.isNotEmpty() && normalized.length <= CardValidation.MAX_TEXT_LENGTH) {
            "Use a name between 1 and ${CardValidation.MAX_TEXT_LENGTH} characters."
        }
        val existing = data.customOptions[field.key].orEmpty()
        if ((defaults(field) + existing).any { it.equals(normalized, ignoreCase = true) }) return data
        require(existing.size < 500) { "This category has reached its custom option limit." }
        return data.copy(customOptions = data.customOptions + (field.key to (existing + normalized)))
    }

    fun detect(number: String, ocrText: String = ""): CardSuggestions {
        val text = normalizeText(ocrText)
        val bank = banks.sortedByDescending(String::length).firstOrNull { candidate ->
            val aliases = bankAliases[candidate].orEmpty() + candidate
            aliases.any { containsPhrase(text, normalizeText(it)) }
        }.orEmpty()
        val product = longestMatch(text, products)
        val type = longestMatch(text, types)
        // A debit-card back nearly always says "authorised signature". Require the printed
        // variant phrase on one OCR line, rather than combining a Visa logo with that instruction.
        val hasVisaSignature = ocrText.lineSequence().any { line ->
            containsPhrase(signatureBoilerplate.replace(normalizeText(line), " "), "visa signature")
        }
        val tier = longestMatch(text, if (hasVisaSignature) tiers else tiers.filterNot { it == "Signature" })
        val textNetwork = longestMatch(text, networks + "Amex").let {
            if (it == "Amex") "American Express" else it
        }
        return CardSuggestions(bank, product, type, textNetwork.ifBlank { networkFromNumber(number) }, tier)
    }

    private fun networkFromNumber(number: String): String {
        val digits = CardValidation.normalizeNumber(number)
        if (digits.any { it !in '0'..'9' }) return ""
        val six = digits.take(6).toIntOrNull()
        val four = digits.take(4).toIntOrNull()
        // Range references are deliberately conservative. BINs do not establish bank, type or tier.
        // Mastercard https://www.mastercard.com/content/dam/public/mastercardcom/lac/cl/home/Reglas_y_Procedimientos_de_Seguridad.pdf
        // Amex https://www.americanexpress.com/content/dam/amex/en-et/network/documents/Getting_Started_Guide.pdf
        // Visa/JCB https://developer.plus.authorize.net/docs/cybs/en-us/test-data/developer/all/so/test-data/best_practices_intro/card_type_id.html
        return when {
            digits.length in 13..19 && digits.startsWith("4") -> "Visa"
            digits.length == 15 && (digits.startsWith("34") || digits.startsWith("37")) -> "American Express"
            digits.length == 16 && (six in 510000..559999 || six in 222100..272099) -> "Mastercard"
            digits.length in 16..19 && four in 3528..3589 -> "JCB"
            else -> ""
        }
    }

    private fun longestMatch(text: String, choices: List<String>): String =
        choices.sortedByDescending(String::length).firstOrNull { containsPhrase(text, normalizeText(it)) }.orEmpty()

    private fun containsPhrase(text: String, phrase: String): Boolean = " $text ".contains(" $phrase ")

    private fun normalizeText(text: String): String = text.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}
