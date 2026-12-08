package app.kardo.vault

import android.util.JsonReader
import android.util.JsonToken
import app.kardo.catalog.CardCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStreamReader
import java.util.Collections
import java.util.TreeMap
import java.util.UUID

data class CardRecord(
    val id: String = UUID.randomUUID().toString(),
    val number: String,
    val expiry: String,
    val holder: String = "",
    val label: String = "",
    val owner: String = "",
    val color: Int = 0,
    val cvv: String = "",
    val bank: String = "",
    val product: String = "",
    val cardType: String = "",
    val network: String = "",
    val tier: String = "",
    val securityGrid: Map<String, String> = emptyMap(),
) {
    override fun toString(): String = "CardRecord(redacted)"
}

data class VaultData(
    val cards: List<CardRecord> = emptyList(),
    val favoriteId: String? = null,
    val customOptions: Map<String, List<String>> = emptyMap(),
) {
    override fun toString(): String = "VaultData(redacted)"
}

object CardValidation {
    const val MAX_TEXT_LENGTH = 120

    fun normalizeNumber(number: String): String = buildString {
        number.forEach { character ->
            when {
                character == '-' || character.isWhitespace() -> Unit
                else -> append(character.digitToIntOrNull()?.let { '0' + it } ?: character)
            }
        }
    }

    fun isValidNumber(number: String): Boolean {
        val digits = normalizeNumber(number)
        if (digits.length !in 8..19 || digits.any { it !in '0'..'9' } || digits.all { it == '0' }) return false
        var sum = 0
        for ((index, character) in digits.reversed().withIndex()) {
            var digit = character - '0'
            if (index % 2 == 1) {
                digit *= 2
                if (digit > 9) digit -= 9
            }
            sum += digit
        }
        return sum % 10 == 0
    }

    fun isValidExpiry(expiry: String): Boolean = expiryPattern.matches(expiry)

    fun isValidCvv(cvv: String): Boolean = cvv.isEmpty() || cvvPattern.matches(cvv)

    fun isValidSecurityGrid(grid: Map<String, String>): Boolean =
        grid.size <= 26 && grid.all { (letter, value) ->
            letter.length == 1 && letter[0] in 'A'..'Z' &&
                value.length in 1..4 && value.all { it in '0'..'9' }
        }

    private val expiryPattern = Regex("(?:0[1-9]|1[0-2])/[0-9]{2}")
    private val cvvPattern = Regex("[0-9]{3,4}")
}

internal object VaultDataCodec {
    const val MAX_CARDS = 1_000
    const val MAX_PAYLOAD_BYTES = 4 * 1024 * 1024
    private val metadataFields = setOf("bank", "product", "cardType", "network", "tier")
    private val cardFields = setOf("id", "number", "expiry", "holder", "label", "owner", "color", "cvv", "securityGrid") + metadataFields
    private const val MAX_CUSTOM_OPTIONS = 500

    fun snapshot(data: VaultData): VaultData {
        require(data.cards.size <= MAX_CARDS) { "Too many cards in the vault." }
        val cards = data.cards.map { card ->
            val number = CardValidation.normalizeNumber(card.number)
            require(CardValidation.isValidNumber(number)) { "Invalid card number." }
            require(card.expiry.isEmpty() || CardValidation.isValidExpiry(card.expiry)) { "Invalid card expiry." }
            require(CardValidation.isValidCvv(card.cvv)) { "Invalid security code." }
            require(CardValidation.isValidSecurityGrid(card.securityGrid)) { "Invalid security grid." }
            val textFields = listOf(card.holder, card.label, card.owner, card.bank, card.product,
                card.cardType, card.network, card.tier)
            require(textFields.all { it.length <= CardValidation.MAX_TEXT_LENGTH }) { "Card text is too long." }
            require(runCatching { UUID.fromString(card.id).toString() }.getOrNull() == card.id) {
                "Invalid card identifier."
            }
            card.copy(number = number, securityGrid = Collections.unmodifiableMap(TreeMap(card.securityGrid)))
        }
        val ids = cards.mapTo(HashSet()) { it.id }
        require(ids.size == cards.size && (data.favoriteId == null || data.favoriteId in ids)) {
            "Invalid vault card references."
        }
        require(data.customOptions.size <= metadataFields.size && data.customOptions.keys.all { it in metadataFields }) {
            "Invalid custom option category."
        }
        val options = data.customOptions.mapValues { (_, values) ->
            require(values.size <= MAX_CUSTOM_OPTIONS) { "Too many custom options." }
            require(values.all { it.isNotBlank() && it.length <= CardValidation.MAX_TEXT_LENGTH }) {
                "Invalid custom option."
            }
            Collections.unmodifiableList(values.map(String::trim).distinctBy { it.lowercase(java.util.Locale.ROOT) })
        }
        return VaultData(Collections.unmodifiableList(cards), data.favoriteId, Collections.unmodifiableMap(options))
    }

    fun encode(data: VaultData): ByteArray {
        val cards = JSONArray()
        data.cards.forEach { card ->
            cards.put(JSONObject().apply {
                put("id", card.id)
                put("number", card.number)
                put("expiry", card.expiry)
                put("holder", card.holder)
                put("label", card.label)
                put("owner", card.owner)
                put("color", card.color)
                put("cvv", card.cvv)
                put("bank", card.bank)
                put("product", card.product)
                put("cardType", card.cardType)
                put("network", card.network)
                put("tier", card.tier)
                put("securityGrid", JSONObject().apply {
                    card.securityGrid.toSortedMap().forEach { (letter, value) -> put(letter, value) }
                })
            })
        }
        val options = JSONObject()
        data.customOptions.forEach { (field, values) -> options.put(field, JSONArray(values)) }
        return JSONObject().put("cards", cards)
            .put("favoriteId", data.favoriteId ?: JSONObject.NULL)
            .put("customOptions", options)
            .toString().toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): VaultData {
        require(bytes.size <= MAX_PAYLOAD_BYTES) { "Vault contents exceed the size limit." }
        try {
            val input = InputStreamReader(bytes.inputStream(), Charsets.UTF_8.newDecoder())
            return JsonReader(input).use { reader ->
                val fields = mutableSetOf<String>()
                val cards = mutableListOf<CardRecord>()
                var favoriteId: String? = null
                var customOptions: Map<String, List<String>> = emptyMap()
                reader.beginObject()
                while (reader.hasNext()) {
                    val field = reader.nextName()
                    check(fields.add(field))
                    when (field) {
                        "cards" -> {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                check(cards.size < MAX_CARDS)
                                cards.add(readCard(reader))
                            }
                            reader.endArray()
                        }
                        "favoriteId" -> {
                            if (reader.peek() == JsonToken.NULL) reader.nextNull()
                            else favoriteId = readString(reader)
                        }
                        "customOptions" -> customOptions = readOptions(reader)
                        else -> error("Unknown vault field.")
                    }
                }
                reader.endObject()
                check(fields.containsAll(setOf("cards", "favoriteId")) && reader.peek() == JsonToken.END_DOCUMENT)
                snapshot(VaultData(cards, favoriteId, customOptions))
            }
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid vault contents.")
        }
    }

    private fun readCard(reader: JsonReader): CardRecord {
        val fields = HashMap<String, String>()
        var color: Int? = null
        var securityGrid: Map<String, String>? = null
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            check(name in cardFields)
            if (name == "securityGrid") {
                check(securityGrid == null)
                securityGrid = readSecurityGrid(reader)
            } else if (name == "color") {
                check(color == null && reader.peek() == JsonToken.NUMBER)
                color = reader.nextInt()
            } else {
                check(fields.put(name, readString(reader)) == null)
            }
        }
        reader.endObject()
        return CardRecord(
            id = fields.getValue("id"),
            number = fields.getValue("number"),
            expiry = fields.getValue("expiry"),
            holder = fields.getValue("holder"),
            label = fields.getValue("label"),
            owner = fields.getValue("owner"),
            color = checkNotNull(color),
            cvv = fields.getValue("cvv"),
            bank = fields["bank"].orEmpty(),
            product = fields["product"].orEmpty(),
            cardType = fields["cardType"].orEmpty(),
            // Infer only for the original schema. A newer record's explicit empty choice is retained.
            network = fields["network"] ?: CardCatalog.detect(fields.getValue("number")).network,
            tier = fields["tier"].orEmpty(),
            securityGrid = securityGrid.orEmpty(),
        )
    }

    private fun readSecurityGrid(reader: JsonReader): Map<String, String> {
        val grid = linkedMapOf<String, String>()
        reader.beginObject()
        while (reader.hasNext()) {
            check(grid.size < 26)
            val letter = reader.nextName()
            check(letter !in grid)
            val value = readString(reader)
            check(letter.length == 1 && letter[0] in 'A'..'Z' &&
                value.length in 1..4 && value.all { it in '0'..'9' })
            grid[letter] = value
        }
        reader.endObject()
        return grid
    }

    private fun readOptions(reader: JsonReader): Map<String, List<String>> {
        val options = linkedMapOf<String, List<String>>()
        reader.beginObject()
        while (reader.hasNext()) {
            val field = reader.nextName()
            check(field in metadataFields && field !in options)
            val values = mutableListOf<String>()
            reader.beginArray()
            while (reader.hasNext()) {
                check(values.size < MAX_CUSTOM_OPTIONS)
                values.add(readString(reader))
            }
            reader.endArray()
            options[field] = values
        }
        reader.endObject()
        return options
    }

    private fun readString(reader: JsonReader): String {
        check(reader.peek() == JsonToken.STRING)
        return reader.nextString()
    }
}
