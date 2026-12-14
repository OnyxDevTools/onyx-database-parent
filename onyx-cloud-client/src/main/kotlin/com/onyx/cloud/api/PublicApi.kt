@file:Suppress("unused", "UNUSED_PARAMETER", "UNCHECKED_CAST")

package com.onyx.cloud.api

import com.onyx.cloud.impl.CascadeBuilderImpl
import com.onyx.cloud.impl.ConditionBuilderImpl
import com.onyx.cloud.impl.OnyxClient
import com.onyx.cloud.impl.OnyxFacadeImpl
import com.onyx.cloud.impl.QueryBuilder
import com.onyx.cloud.impl.QueryCondition
import com.google.gson.annotations.SerializedName
import java.math.BigInteger
import java.util.Date
import kotlin.reflect.KClass

/**
 * The primary entry point to the Onyx SDK. This facade provides access to database initialization.
 *
 * Example usage:
 * ```kotlin
 * val config = OnyxConfig(databaseId = "your-db-id", apiKey = "...", apiSecret = "...")
 * val db = onyx.init<AppSchema>(config)
 * ```
 */
val onyx: OnyxFacade = OnyxFacadeImpl

/**
 * Defines the supported operators for building query criteria in a `where` clause.
 * These operators are used to compare fields with specified values.
 */
enum class QueryCriteriaOperator {
    EQUAL,
    NOT_EQUAL,
    IN,
    NOT_IN,
    GREATER_THAN,
    GREATER_THAN_EQUAL,
    LESS_THAN,
    LESS_THAN_EQUAL,
    MATCHES,
    NOT_MATCHES,
    BETWEEN,
    NOT_BETWEEN,
    LIKE,
    NOT_LIKE,
    CONTAINS,
    CONTAINS_IGNORE_CASE,
    NOT_CONTAINS,
    NOT_CONTAINS_IGNORE_CASE,
    STARTS_WITH,
    NOT_STARTS_WITH,
    IS_NULL,
    NOT_NULL,
    /** Explicitly approximate, bounded admission from an ordinary secondary index. */
    CANDIDATES,
    /** Explicitly approximate, bounded lexical search admission. */
    SEARCH_CANDIDATES,
    /** Explicitly approximate, bounded native-HNSW nearest-neighbor admission. */
    HNSW_CANDIDATES,
    /** High-level bounded lexical, semantic-HNSW, or hybrid search. */
    SEARCH
}

/**
 * Special attribute name used for full-text search queries.
 */
const val FULL_TEXT_ATTRIBUTE = "__full_text__"

/**
 * Default table name used for full-text searches across all tables.
 */
const val FULL_TEXT_ALL_TABLE = "ALL"

/**
 * Defines a fingerprint-backed full-text query with an optional minimum match score.
 */
data class FullTextQuery(
    val queryText: String,
    val minScore: Float? = null
)

/** Search strategy used by the ergonomic natural-language API. */
enum class SearchMode {
    @SerializedName("lexical")
    LEXICAL,

    @SerializedName("semantic")
    SEMANTIC,

    @SerializedName("hybrid")
    HYBRID
}

/** Lexical term admission policy. */
enum class SearchMatch {
    @SerializedName("all")
    ALL,

    @SerializedName("any")
    ANY
}

/** Options for bounded lexical, semantic-HNSW, or hybrid natural-language search. */
data class SearchOptions @JvmOverloads constructor(
    val mode: SearchMode = SearchMode.HYBRID,
    val match: SearchMatch = SearchMatch.ANY,
    val minScore: Float? = null,
    val maxCandidates: Int = DEFAULT_SEARCH_CANDIDATES,
) {
    init {
        require(minScore == null || minScore.isFinite() && minScore in 0f..1f) {
            "minScore must be finite and between 0 and 1"
        }
        require(maxCandidates in 1..MAX_SEARCH_CANDIDATES) {
            "maxCandidates must be between 1 and $MAX_SEARCH_CANDIDATES"
        }
        require(mode != SearchMode.HYBRID || maxCandidates >= 2) {
            "Hybrid search requires maxCandidates to be at least 2"
        }
    }
}

/** Canonical fail-closed value sent with the dedicated `SEARCH` operator. */
data class SearchQuery(
    val text: String,
    val mode: SearchMode,
    val match: SearchMatch,
    val minScore: Float?,
    val maxCandidates: Int,
) {
    init {
        require(text.isNotBlank()) { "Search text must not be blank" }
        require(minScore == null || minScore.isFinite() && minScore in 0f..1f) {
            "minScore must be finite and between 0 and 1"
        }
        require(maxCandidates in 1..MAX_SEARCH_CANDIDATES) {
            "maxCandidates must be between 1 and $MAX_SEARCH_CANDIDATES"
        }
        require(mode != SearchMode.HYBRID || maxCandidates >= 2) {
            "Hybrid search requires maxCandidates to be at least 2"
        }
    }

    constructor(text: String, options: SearchOptions) : this(
        text = text,
        mode = options.mode,
        match = options.match,
        minScore = options.minScore,
        maxCandidates = options.maxCandidates,
    )
}

const val DEFAULT_SEARCH_CANDIDATES: Int = 1_000
const val MAX_SEARCH_CANDIDATES: Int = 5_000

/**
 * Lossless JSON representation of one semantic routing signature.
 *
 * All 64-bit values use strings so JavaScript and generic JSON decoders cannot round them.
 * [fingerprint] and [bands] use unsigned hexadecimal words (`0x` plus 16 digits), while
 * [calibrationId] is normally a signed decimal string. The current database index contract uses
 * exactly four equal-width bands, ordered from the least-significant fingerprint bits upward: a
 * 64-bit fingerprint therefore maps to four 16-bit bands.
 */
data class SemanticVectorSignature @JvmOverloads constructor(
    val calibrationId: String,
    val bucketId: Int,
    val cells: List<Int>,
    val cellCounts: List<Int>,
    val fingerprint: List<String>,
    val bands: List<String>,
    val boundaryConfidence: Float = 0f
) {
    init {
        require(parseSemanticWireLong(calibrationId, "calibrationId") != 0L) {
            "calibrationId must be non-zero"
        }
        require(bucketId >= 0) { "bucketId must be non-negative" }
        require(cells.isNotEmpty()) { "At least one product cell is required" }
        require(cellCounts.size == cells.size) {
            "cellCounts must contain one cardinality per product cell"
        }
        var packedBucket = 0L
        var bucketSpace = 1L
        cells.indices.forEach { axis ->
            val count = cellCounts[axis]
            require(count >= 2) { "Each component must contain at least 2 cells" }
            require(cells[axis] in 0 until count) {
                "Product cell ${cells[axis]} is outside axis $axis bounds 0..${count - 1}"
            }
            bucketSpace *= count.toLong()
            require(bucketSpace <= Int.MAX_VALUE.toLong()) {
                "Product-cell space exceeds the supported Int bucket domain"
            }
            packedBucket = packedBucket * count.toLong() + cells[axis].toLong()
        }
        require(bucketId == packedBucket.toInt()) {
            "bucketId does not match the mixed-radix product cells"
        }

        val words = fingerprint.mapIndexed { index, word ->
            parseSemanticWireLong(word, "fingerprint[$index]")
        }.toLongArray()
        require(words.size in 1..4) { "Fingerprint size must be between 64 and 256 bits" }
        require(bands.size == SEMANTIC_BAND_COUNT) {
            "Semantic fingerprints currently require exactly four equal-width bands"
        }
        val parsedBands = bands.mapIndexed { index, band ->
            parseSemanticWireLong(band, "bands[$index]")
        }.toLongArray()
        require(parsedBands.contentEquals(splitSemanticFingerprintIntoFourBands(words))) {
            "Bands do not represent four equal portions of the fingerprint"
        }
        require(boundaryConfidence.isFinite() && boundaryConfidence in 0f..1f) {
            "boundaryConfidence must be finite and between zero and one"
        }
    }

    /** Convenience constructor that computes the four wire bands from raw JVM fingerprint words. */
    @JvmOverloads
    constructor(
        calibrationId: Long,
        bucketId: Int,
        cells: IntArray,
        cellCounts: IntArray,
        fingerprint: LongArray,
        boundaryConfidence: Float = 0f
    ) : this(
        calibrationId = calibrationId.toString(),
        bucketId = bucketId,
        cells = cells.toList(),
        cellCounts = cellCounts.toList(),
        fingerprint = fingerprint.map(::semanticWireWord),
        bands = splitSemanticFingerprintIntoFourBands(fingerprint).map(::semanticWireWord),
        boundaryConfidence = boundaryConfidence
    )
}

/**
 * Public Cloud query DTO for lexical, semantic, or hybrid search. Lexical-only search is exact
 * unless submitted through the dedicated `SEARCH_CANDIDATES` operator.
 */
data class VectorSearchQuery @JvmOverloads constructor(
    val text: String?,
    val semantic: SemanticVectorSignature? = null,
    val minScore: Float? = null,
    val nearbyBucketRadius: Int = 1,
    val maxCandidates: Int = 1_000,
    val requireAllTerms: Boolean = true
) {
    init {
        require(text == null || text.isNotBlank()) { "text must be non-blank when supplied" }
        require(text != null || semantic != null) {
            "VectorSearchQuery must contain text and/or a semantic signature"
        }
        require(minScore == null || minScore.isFinite()) { "minScore must be finite" }
        require(nearbyBucketRadius >= 0) { "nearbyBucketRadius must be non-negative" }
        require(maxCandidates in 1..MAX_VECTOR_SEARCH_CANDIDATES) {
            "maxCandidates must be between 1 and $MAX_VECTOR_SEARCH_CANDIDATES"
        }
    }

    /** Convenience constructor for semantic-only bounded search. */
    @JvmOverloads
    constructor(
        semantic: SemanticVectorSignature,
        minScore: Float? = null,
        nearbyBucketRadius: Int = 1,
        maxCandidates: Int = 1_000,
        requireAllTerms: Boolean = true
    ) : this(
        text = null,
        semantic = semantic,
        minScore = minScore,
        nearbyBucketRadius = nearbyBucketRadius,
        maxCandidates = maxCandidates,
        requireAllTerms = requireAllTerms
    )
}

/**
 * Lossless Cloud wire request for bounded native-HNSW candidate admission.
 *
 * [calibrationId] is decimal text because arbitrary signed 64-bit identifiers cannot be encoded
 * exactly by every JSON implementation. [efSearch] is a physical distance-evaluation budget,
 * while [maxCandidates] caps the admitted result set. Callers should exactly rerank these
 * approximate candidates when full-precision embeddings are available.
 */
data class HnswSearchQuery @JvmOverloads constructor(
    val calibrationId: String,
    val vector: List<Float>,
    val maxCandidates: Int = DEFAULT_HNSW_CANDIDATES,
    val efSearch: Int = maxOf(DEFAULT_HNSW_EF_SEARCH, maxCandidates),
    val minScore: Float? = null,
    val formatVersion: Int = HNSW_QUERY_FORMAT_VERSION,
) {
    init {
        require(formatVersion == HNSW_QUERY_FORMAT_VERSION) {
            "Unsupported HNSW query formatVersion $formatVersion; expected $HNSW_QUERY_FORMAT_VERSION"
        }
        require(parseHnswCalibrationId(calibrationId) != 0L) {
            "HNSW calibrationId must be non-zero"
        }
        require(vector.size in 1..MAX_HNSW_VECTOR_DIMENSION) {
            "HNSW vector dimensions must be between 1 and $MAX_HNSW_VECTOR_DIMENSION"
        }
        var squaredMagnitude = 0.0
        vector.forEach { value ->
            require(value.isFinite()) { "HNSW vector values must be finite" }
            squaredMagnitude += value.toDouble() * value.toDouble()
        }
        require(squaredMagnitude.isFinite() && squaredMagnitude > 0.0) {
            "HNSW vector must have a non-zero finite norm"
        }
        require(maxCandidates in 1..MAX_HNSW_CANDIDATES) {
            "HNSW maxCandidates must be between 1 and $MAX_HNSW_CANDIDATES"
        }
        require(efSearch in maxCandidates..MAX_HNSW_EF_SEARCH) {
            "HNSW efSearch must be between maxCandidates and $MAX_HNSW_EF_SEARCH"
        }
        require(minScore == null || minScore.isFinite() && minScore in -1f..1f) {
            "HNSW minScore must be finite and between -1 and 1"
        }
    }

    /** JVM-friendly constructor that retains the calibration identifier losslessly on the wire. */
    @JvmOverloads
    constructor(
        calibrationId: Long,
        vector: FloatArray,
        maxCandidates: Int = DEFAULT_HNSW_CANDIDATES,
        efSearch: Int = maxOf(DEFAULT_HNSW_EF_SEARCH, maxCandidates),
        minScore: Float? = null,
    ) : this(
        calibrationId = calibrationId.toString(),
        vector = vector.toList(),
        maxCandidates = maxCandidates,
        efSearch = efSearch,
        minScore = minScore,
        formatVersion = HNSW_QUERY_FORMAT_VERSION,
    )
}

const val HNSW_QUERY_FORMAT_VERSION: Int = 1
const val DEFAULT_HNSW_CANDIDATES: Int = 1_000
const val DEFAULT_HNSW_EF_SEARCH: Int = 1_000
const val MAX_HNSW_CANDIDATES: Int = 5_000
const val MAX_HNSW_EF_SEARCH: Int = 20_000
const val MAX_HNSW_VECTOR_DIMENSION: Int = 16_384

private fun parseHnswCalibrationId(value: String): Long {
    val text = value.trim()
    require(text.isNotEmpty()) { "HNSW calibrationId must not be blank" }
    return try {
        BigInteger(text).longValueExact()
    } catch (_: NumberFormatException) {
        throw IllegalArgumentException("HNSW calibrationId must be a signed decimal 64-bit value")
    } catch (_: ArithmeticException) {
        throw IllegalArgumentException("HNSW calibrationId exceeds the signed 64-bit range")
    }
}

/**
 * Explicitly approximate admission from one ordinary secondary index.
 *
 * One [values] item is bounded `EQUAL`; multiple items are bounded `IN`. Fair request-order rounds
 * share [maxCandidates] physical posting visits. `totalResults` reports only rows
 * admitted by this sample (before an ordinary response `limit`), never the exhaustive index count.
 * Use ordinary `EQUAL`/`IN` whenever an exact result set or total is required.
 */
data class ApproximateIndexCandidateQuery @JvmOverloads constructor(
    val values: List<Any?>,
    val maxCandidates: Int = DEFAULT_APPROXIMATE_INDEX_CANDIDATES
) {
    init {
        require(maxCandidates in 1..MAX_APPROXIMATE_INDEX_CANDIDATES) {
            "maxCandidates must be between 1 and $MAX_APPROXIMATE_INDEX_CANDIDATES"
        }
        require(values.isNotEmpty()) { "Approximate index candidates require at least one route value" }
        require(values.size <= MAX_APPROXIMATE_INDEX_ROUTE_VALUES) {
            "Approximate index candidate routes cannot exceed $MAX_APPROXIMATE_INDEX_ROUTE_VALUES values"
        }
        require(values.none { it == null }) { "Approximate index candidate route values cannot be null" }
    }

    constructor(
        value: Any,
        maxCandidates: Int = DEFAULT_APPROXIMATE_INDEX_CANDIDATES
    ) : this(listOf(value), maxCandidates)
}

const val DEFAULT_APPROXIMATE_INDEX_CANDIDATES: Int = 1_000
const val MAX_APPROXIMATE_INDEX_CANDIDATES: Int = 5_000
const val MAX_APPROXIMATE_INDEX_ROUTE_VALUES: Int = 5_000

private fun semanticWireWord(value: Long): String =
    "0x" + java.lang.Long.toUnsignedString(value, 16).padStart(16, '0')

private fun parseSemanticWireLong(value: String, field: String): Long {
    val text = value.trim()
    require(text.isNotEmpty()) { "$field must not be blank" }
    val unsignedHex = when {
        text.startsWith("0x", ignoreCase = true) -> text.substring(2)
        text.any { it in 'a'..'f' || it in 'A'..'F' } -> text
        else -> null
    }
    return if (unsignedHex != null) {
        require(unsignedHex.isNotEmpty() && unsignedHex.all(::isSemanticHexDigit)) {
            "$field must be a signed decimal or unsigned hexadecimal 64-bit value"
        }
        val parsed = BigInteger(unsignedHex, 16)
        require(parsed.bitLength() <= Long.SIZE_BITS) { "$field exceeds 64 bits" }
        parsed.toLong()
    } else {
        try {
            BigInteger(text).longValueExact()
        } catch (_: NumberFormatException) {
            throw IllegalArgumentException("$field must be a signed decimal or unsigned hexadecimal 64-bit value")
        } catch (_: ArithmeticException) {
            throw IllegalArgumentException("$field exceeds the signed 64-bit range")
        }
    }
}

private fun isSemanticHexDigit(value: Char): Boolean =
    value in '0'..'9' || value in 'a'..'f' || value in 'A'..'F'

private fun splitSemanticFingerprintIntoFourBands(fingerprint: LongArray): LongArray {
    require(fingerprint.size in 1..4) { "Fingerprint size must be between 64 and 256 bits" }
    val bitCount = fingerprint.size * Long.SIZE_BITS
    val bandBits = bitCount / SEMANTIC_BAND_COUNT
    return LongArray(SEMANTIC_BAND_COUNT) { bandIndex ->
        var band = 0L
        val firstBit = bandIndex * bandBits
        for (bandBit in 0 until bandBits) {
            val sourceBit = firstBit + bandBit
            val isSet = (fingerprint[sourceBit / Long.SIZE_BITS] ushr
                (sourceBit % Long.SIZE_BITS)) and 1L
            if (isSet != 0L) band = band or (1L shl bandBit)
        }
        band
    }
}

private const val SEMANTIC_BAND_COUNT = 4

/** Public hard ceiling for semantic/hybrid candidate admission and scoring work. */
const val MAX_VECTOR_SEARCH_CANDIDATES: Int = 5_000

/**
 * Specifies the logical operator used to join multiple conditions in a query.
 */
enum class LogicalOperator {
    /** Joins conditions with a logical AND. */
    AND,

    /** Joins conditions with a logical OR. */
    OR
}

/**
 * Defines the direction for sorting query results.
 */
enum class SortOrder {
    /** Sorts results in ascending order. */
    ASC,

    /** Sorts results in descending order. */
    DESC
}

/**
 * Represents a sorting instruction for a query, specifying the field and direction.
 *
 * @property field The name of the field to order the results by.
 * @property order The sort direction, either [SortOrder.ASC] or [SortOrder.DESC].
 *
 * Example usage:
 * ```kotlin
 * // Creates a descending sort instruction for the 'age' field.
 * val sortByAgeDesc = Sort("age", SortOrder.DESC)
 *
 * // It's often more convenient to use the asc() and desc() helper functions.
 * val sortByNameAsc = asc("name")
 *
 * // Use in a query:
 * db.from<User>().orderBy(desc("age"), asc("name")).list()
 * ```
 */
data class Sort(
    val field: String,
    val order: SortOrder
)

/**
 * Represents a basic document or file stored within the Onyx system.
 *
 * @property documentId The unique identifier for the document.
 * @property path The storage path or location of the document.
 * @property created The timestamp when the document was created.
 * @property updated The timestamp when the document was last updated.
 * @property mimeType The MIME type of the document content (e.g., "image/jpeg").
 * @property content The actual content of the document, typically as a Base64 encoded string.
 *
 * Example usage:
 * ```kotlin
 * val myDocument = OnyxDocument(
 * mimeType = "text/plain",
 * content = "SGVsbG8sIFdvcmxkIQ==" // "Hello, World!" in Base64
 * )
 * val savedDocument = db.saveDocument(myDocument)
 * ```
 */
data class OnyxDocument(
    val documentId: String = "",
    val path: String = "null",
    val created: Date = Date(),
    val updated: Date = Date(),
    val mimeType: String? = null,
    val content: String = ""
)

/**
 * A specialized list that represents a paginated collection of query results.
 * It provides the records for the current page and convenience methods for pagination,
 * iteration, and aggregation across the entire result set.
 *
 * @param T The type of the elements in the results.
 *
 * Example usage:
 * ```kotlin
 * var results: IQueryResults<User> = db.from<User>().pageSize(50).list()
 *
 * // Process the first page
 * results.forEachOnPage { user -> println(user.name) }
 *
 * // Fetch the next page if it exists
 * results.nextPage?.let { token ->
 * results = db.from<User>().pageSize(50).nextPage(token).list()
 * }
 *
 * // Or, iterate through all users across all pages automatically
 * results.forEachAll { user ->
 * println("Processing user: ${user.name}")
 * true // return true to continue iteration
 * }
 * ```
 */
interface IQueryResults<T : Any> : List<T> {

    /** A token representing the next page of results. It is `null` if this is the last page. */
    val nextPage: String?

    /**
     * Returns the first record in the current page.
     * @return The first element.
     * @throws NoSuchElementException if the result set is empty.
     */
    fun first(): T

    /**
     * Returns the first record in the current page, or `null` if the result set is empty.
     * @return The first element, or `null`.
     */
    fun firstOrNull(): T?

    /**
     * Performs the given [action] on each record *on the current page only*.
     * @param action The action to perform on each element.
     */
    fun forEachOnPage(action: (T) -> Unit)

    /**
     * Iterates over every record across *all pages* of the result set, fetching subsequent pages
     * as needed. The iteration can be stopped early by returning `false` from the [action].
     *
     * @param action The action to perform on each element. Return `true` to continue, `false` to stop.
     */
    fun forEachAll(action: (T) -> Boolean)

    /**
     * Iterates through the result set *page by page*, fetching subsequent pages as needed.
     * The iteration can be stopped early by returning `false` from the [action].
     *
     * @param action The action to perform on each page (a `List<T>`). Return `true` to continue, `false` to stop.
     */
    fun forEachPage(action: (List<T>) -> Boolean)

    /**
     * Fetches and collects all records from every page into a single, comprehensive list.
     * **Warning**: This can consume significant memory for very large result sets.
     * @return A list containing all records from all pages.
     */
    fun getAllRecords(): List<T>

    /**
     * Filters all records across all pages using the given [predicate].
     * @param predicate The condition to filter by.
     * @return A new list containing only the elements that match the predicate.
     */
    fun filterAll(predicate: (T) -> Boolean): List<T>

    /**
     * Maps all records across all pages using the given [transform] function.
     * @param transform The function to apply to each element.
     * @return A new list containing the transformed elements.
     */
    fun <R> mapAll(transform: (T) -> R): List<R>

    /**
     * Extracts the values of a specific [field] from all records across all pages.
     * @param field The name of the field to extract.
     * @return A list of the values for the specified field.
     */
    fun values(field: String): List<Any?>

    /**
     * Executes the given [action] for each item across all pages in parallel. This can improve
     * performance for CPU-bound operations but does not guarantee order.
     *
     * @param action The action to perform on each element.
     */
    fun forEachPageParallel(action: (T) -> Unit)

    // --- Aggregation Functions ---

    /** Returns the maximum value among all records across all pages using the given [selector]. */
    fun maxOfDouble(selector: (T) -> Double): Double

    /** Returns the minimum value among all records across all pages using the given [selector]. */
    fun minOfDouble(selector: (T) -> Double): Double

    /** Returns the sum of all values produced by the [selector] function across all pages. */
    fun sumOfDouble(selector: (T) -> Double): Double

    /** Returns the maximum value among all records across all pages using the given [selector]. */
    fun maxOfFloat(selector: (T) -> Float): Float

    /** Returns the minimum value among all records across all pages using the given [selector]. */
    fun minOfFloat(selector: (T) -> Float): Float

    /** Returns the sum of all values produced by the [selector] function across all pages. */
    fun sumOfFloat(selector: (T) -> Float): Float

    /** Returns the maximum value among all records across all pages using the given [selector]. */
    fun maxOfInt(selector: (T) -> Int): Int

    /** Returns the minimum value among all records across all pages using the given [selector]. */
    fun minOfInt(selector: (T) -> Int): Int

    /** Returns the sum of all values produced by the [selector] function across all pages. */
    fun sumOfInt(selector: (T) -> Int): Int

    /** Returns the maximum value among all records across all pages using the given [selector]. */
    fun maxOfLong(selector: (T) -> Long): Long

    /** Returns the minimum value among all records across all pages using the given [selector]. */
    fun minOfLong(selector: (T) -> Long): Long

    /** Returns the sum of all values produced by the [selector] function across all pages. */
    fun sumOfLong(selector: (T) -> Long): Long

    /** Returns the sum of all values produced by the [selector] function across all pages. */
    fun sumOfBigInt(selector: (T) -> BigInteger): BigInteger
}

/**
 * A builder interface for constructing complex query conditions by chaining criteria together
 * with logical [AND][and] and [OR][or] operators.
 *
 * Example usage:
 * ```kotlin
 * // Find users who are 18 or older AND (live in "New York" OR are an "admin")
 * val results = db.from<User>().where(
 * ("age" gte 18) and (("city" eq "New York") or ("role" eq "admin"))
 * ).list()
 * ```
 */
interface IConditionBuilder {
    /**
     * Combines the current condition with another condition using a logical `AND`.
     *
     * @param builder The other condition builder to combine with.
     * @return This builder instance for further chaining.
     */
    fun and(builder: IConditionBuilder): IConditionBuilder

    /**
     * Combines the current condition with a raw [QueryCriteria] using a logical `AND`.
     *
     * @param criteria The criteria to add to the condition.
     * @return This builder instance for further chaining.
     */
    fun and(criteria: QueryCriteria): IConditionBuilder

    /**
     * Combines the current condition with another condition using a logical `OR`.
     *
     * @param builder The other condition builder to combine with.
     * @return This builder instance for further chaining.
     */
    fun or(builder: IConditionBuilder): IConditionBuilder

    /**
     * Combines the current condition with a raw [QueryCriteria] using a logical `OR`.
     *
     * @param criteria The criteria to add to the condition.
     * @return This builder instance for further chaining.
     */
    fun or(criteria: QueryCriteria): IConditionBuilder

    /**
     * Finalizes and builds the composed condition object.
     *
     * @return The resulting [QueryCondition], or `null` if no conditions were added.
     */
    fun toCondition(): QueryCondition?
}

/**
 * Represents a single comparison criteria within a query's `where` clause.
 *
 * @property field The name of the field to be compared.
 * @property operator The [QueryCriteriaOperator] used for the comparison (e.g., [EQUAL][QueryCriteriaOperator.EQUAL]).
 * @property value The value to compare against. Can be `null` for operators like [IS_NULL][QueryCriteriaOperator.IS_NULL].
 */
data class QueryCriteria(
    val field: String,
    val operator: QueryCriteriaOperator,
    val value: Any? = null
)

/**
 * A fluent builder for constructing and executing database queries for fetching, updating,
 * or deleting records, as well as establishing real-time data streams.
 */
interface IQueryBuilder {

    /**
     * Specifies a subset of fields to be returned in the query results. Can also be used
     * with aggregation functions.
     *
     * @param fields The field names or aggregation functions to select.
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * // Select only the 'name' and 'email' fields
     * db.from<User>().select("name", "email").list()
     *
     * // Use with aggregation
     * db.from<Product>()
     * .select("category", avg("price"), count("id"))
     * .groupBy("category")
     * .list()
     * ```
     */
    fun select(vararg fields: String): IQueryBuilder

    /**
     * Resolves and includes related data or computed values by name.
     * @param values The names of the resolvers to execute.
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * // Assuming a 'latestOrder' resolver is defined for the User entity
     * val userWithOrder = db.from<User>().resolve("latestOrder").firstOrNull()
     * ```
     */
    fun resolve(vararg values: String): IQueryBuilder

    /**
     * Adds a filter condition to the query's `WHERE` clause.
     * @param builder An [IConditionBuilder] that defines the filter logic.
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * db.from<User>()
     * .where(("age" gte 18) and ("city" eq "New York"))
     * .list()
     * ```
     */
    fun where(builder: IConditionBuilder): IQueryBuilder

    /**
     * Adds a full-text search clause to the query's `WHERE` conditions.
     *
     * @param queryText The text to search for.
     * @param minScore Optional minimum score threshold for matches.
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * db.from<Article>()
     * .search("storm warning")
     * .list<Article>()
     * ```
     */
    fun search(queryText: String, minScore: Float? = null): IQueryBuilder

    /** Adds a high-level lexical, semantic-HNSW, or hybrid search clause. */
    fun search(queryText: String, options: SearchOptions): IQueryBuilder = and(
        ConditionBuilderImpl(
            QueryCriteria(
                FULL_TEXT_ATTRIBUTE,
                QueryCriteriaOperator.SEARCH,
                SearchQuery(queryText, options),
            )
        )
    )

    /** Adds a bounded semantic or hybrid search clause. */
    fun search(searchQuery: VectorSearchQuery): IQueryBuilder = and(
        ConditionBuilderImpl(
            QueryCriteria(FULL_TEXT_ATTRIBUTE, QueryCriteriaOperator.MATCHES, searchQuery)
        )
    )

    /**
     * Seeds a physically bounded lexical candidate search. It must be the sole criterion. For a
     * partitioned table, call [inPartition] with one concrete partition.
     */
    fun approximateSearch(searchQuery: VectorSearchQuery): IQueryBuilder {
        require(!searchQuery.text.isNullOrBlank() && searchQuery.semantic == null) {
            "SEARCH_CANDIDATES supports text-only VectorSearchQuery values"
        }
        return and(
            ConditionBuilderImpl(
                QueryCriteria(
                    FULL_TEXT_ATTRIBUTE,
                    QueryCriteriaOperator.SEARCH_CANDIDATES,
                    searchQuery
                )
            )
        )
    }

    /** Convenience overload for bounded lexical candidate admission. */
    fun approximateSearch(
        queryText: String,
        minScore: Float? = null,
        maxCandidates: Int = 1_000,
        requireAllTerms: Boolean = true
    ): IQueryBuilder = approximateSearch(
        VectorSearchQuery(
            text = queryText,
            minScore = minScore,
            maxCandidates = maxCandidates,
            requireAllTerms = requireAllTerms
        )
    )

    /**
     * Seeds a physically bounded native-HNSW candidate request. It must be the sole criterion.
     * For a partitioned table, call [inPartition] with one concrete partition.
     */
    fun hnswCandidates(searchQuery: HnswSearchQuery): IQueryBuilder = and(
        ConditionBuilderImpl(
            QueryCriteria(
                FULL_TEXT_ATTRIBUTE,
                QueryCriteriaOperator.HNSW_CANDIDATES,
                searchQuery
            )
        )
    )

    /** Compatibility shortcut; prefer `where(approximateCandidates(...))`. */
    @Deprecated("Use where(approximateCandidates(...)) so CANDIDATES is expressed as a condition")
    fun approximateCandidates(
        attribute: String,
        candidateQuery: ApproximateIndexCandidateQuery
    ): IQueryBuilder = and(
        ConditionBuilderImpl(
            QueryCriteria(attribute, QueryCriteriaOperator.CANDIDATES, candidateQuery)
        )
    )

    /** Bounded `EQUAL`-style candidate admission. */
    @Deprecated("Use where(approximateCandidates(...)) so CANDIDATES is expressed as a condition")
    fun approximateCandidates(
        attribute: String,
        value: Any,
        maxCandidates: Int = DEFAULT_APPROXIMATE_INDEX_CANDIDATES
    ): IQueryBuilder = and(
        com.onyx.cloud.api.approximateCandidates(
            attribute,
            ApproximateIndexCandidateQuery(value, maxCandidates)
        )
    )

    /** Bounded `IN`-style admission with one shared physical visit budget. */
    @Deprecated("Use where(approximateCandidates(...)) so CANDIDATES is expressed as a condition")
    fun approximateCandidates(
        attribute: String,
        values: Collection<Any>,
        maxCandidates: Int = DEFAULT_APPROXIMATE_INDEX_CANDIDATES
    ): IQueryBuilder = and(
        com.onyx.cloud.api.approximateCandidates(
            attribute,
            ApproximateIndexCandidateQuery(values.toList(), maxCandidates)
        )
    )

    /** Convenience overload for a semantic-only bounded search. */
    fun search(
        signature: SemanticVectorSignature,
        minScore: Float? = null,
        nearbyBucketRadius: Int = 1,
        maxCandidates: Int = 1_000
    ): IQueryBuilder = search(
        VectorSearchQuery(
            semantic = signature,
            minScore = minScore,
            nearbyBucketRadius = nearbyBucketRadius,
            maxCandidates = maxCandidates
        )
    )

    /**
     * Adds an additional filter condition, joined with the existing one by `AND`.
     * @param builder An [IConditionBuilder] that defines the additional filter logic.
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * db.from<User>()
     * .where("status" eq "active")
     * .and("age" gte 21)
     * .list()
     * ```
     */
    fun and(builder: IConditionBuilder): IQueryBuilder

    /**
     * Adds an additional filter condition, joined with the existing one by `OR`.
     * @param builder An [IConditionBuilder] that defines the alternative filter logic.
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * db.from<User>()
     * .where("role" eq "admin")
     * .or("isSuperUser" eq true)
     * .list()
     * ```
     */
    fun or(builder: IConditionBuilder): IQueryBuilder

    /**
     * Specifies the ordering of the query results.
     * @param sorts One or more [Sort] objects, typically created with [asc] or [desc].
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * db.from<User>()
     * .orderBy(desc("age"), asc("name"))
     * .list()
     * ```
     */
    fun orderBy(vararg sorts: Sort): IQueryBuilder

    /**
     * Groups the results by one or more fields, for use with aggregate functions in `select`.
     * @param fields The field names to group by.
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * db.from<Product>()
     * .select("category", avg("price"))
     * .groupBy("category")
     * .list()
     * ```
     */
    fun groupBy(vararg fields: String): IQueryBuilder

    /**
     * Ensures that only distinct (unique) records are returned.
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * // Get a list of unique cities where users live
     * db.select("city").from<User>().distinct().list()
     * ```
     */
    fun distinct(): IQueryBuilder

    /**
     * Limits the maximum number of records returned by the query.
     * @param n The maximum number of records.
     * @return This builder for chaining.
     */
    fun limit(n: Int): IQueryBuilder

    /**
     * Restricts the query to a specific data partition.
     * @param partition The name of the partition.
     * @return This builder for chaining.
     */
    fun inPartition(partition: String): IQueryBuilder

    /**
     * Sets the number of records to retrieve per page for paginated queries.
     * @param n The page size.
     * @return This builder for chaining.
     */
    fun pageSize(n: Int): IQueryBuilder

    /**
     * Specifies the token to use for fetching the next page of results from a previous query.
     * The token is obtained from [IQueryResults.nextPage].
     * @param token The next page token.
     * @return This builder for chaining.
     */
    fun nextPage(token: String): IQueryBuilder

    /** Executes the query and returns the total count of matching records. */
    fun count(): Int

    /**
     * Executes the query and returns the results as a paginated list.
     * @return An [IQueryResults] object containing the first page of data.
     */
    fun <T : Any> list(): IQueryResults<T>

    /**
     * Executes the query and returns the first matching record, or `null` if no records are found.
     * This is an efficient way to retrieve a single optional item.
     */
    fun <T : Any> firstOrNull(): T?

    /**
     * Executes the query and returns exactly one record.
     * @return The single matching record.
     * @throws IllegalStateException if zero or more than one record is found.
     */
    fun <T : Any> one(): T?

    /**
     * Specifies the field updates to be applied in an `update` operation.
     * @param updates Pairs of field names and their new values.
     * @return This builder for chaining.
     *
     * Example usage:
     * ```kotlin
     * db.from<User>()
     * .where("id" eq "user-123")
     * .setUpdates("status" to "inactive", "lastLogin" to Date())
     * .update()
     * ```
     */
    fun setUpdates(vararg updates: Pair<String, Any?>): IQueryBuilder

    /**
     * Executes an update operation based on the query's `where` clause and `setUpdates`.
     * @return The number of records updated.
     */
    fun update(): Int

    /**
     * Executes a delete operation based on the query's `where` clause.
     * @return The number of records deleted.
     */
    fun delete(): Int

    // --- Stream Functions ---

    /** Registers a listener that is invoked when a new item matching the query is added. */
    fun <T : Any> onItemAdded(listener: (T) -> Unit): IQueryBuilder

    /** Registers a listener that is invoked when a matching item is updated. */
    fun <T : Any> onItemUpdated(listener: (T) -> Unit): IQueryBuilder

    /** Registers a listener that is invoked when a matching item is deleted. */
    fun <T : Any> onItemDeleted(listener: (T) -> Unit): IQueryBuilder

    /** Registers a generic listener that is invoked for any change (add, update, delete). */
    fun <T : Any> onItem(listener: (T) -> Unit): IQueryBuilder

    /**
     * Starts a real-time data stream based on the query.
     * @param includeQueryResults If `true`, the initial set of query results will be streamed before live updates.
     * @param keepAlive If `true`, the stream will attempt to reconnect automatically on failure.
     * @return An [IStreamSubscription] to manage the stream's lifecycle.
     *
     * Example usage:
     * ```kotlin
     * val query = db.from<Message>().where("chatRoomId" eq "room-42")
     *
     * val subscription = query
     * .onItemAdded { newMessage: Message -> println("New message: ${newMessage.text}") }
     * .onItemUpdated { updatedMessage: Message -> println("Edited: ${updatedMessage.text}") }
     * .stream()
     *
     * // ... later, to stop listening
     * subscription.close()
     * ```
     */
    fun <T> stream(includeQueryResults: Boolean = false, keepAlive: Boolean = false): IStreamSubscription
}

/**
 * Sets the target table for the query using a reified type parameter.
 * This provides a more convenient, type-safe way to specify the table name.
 *
 * @param T The entity class, whose simple name will be used as the table name.
 * @return The [IQueryBuilder] instance for chaining.
 *
 * Example usage:
 * ```kotlin
 * // The table name "User" is inferred from the User class
 * val userQuery = db.from<User>().where("age" gte 18).list()
 * ```
 */
inline fun <reified T> IQueryBuilder.from(): IQueryBuilder {
    (this as? QueryBuilder)?.apply {
        this.table = T::class.simpleName!!
        this.type = T::class
    }
    return this
}

/**
 * Represents an active subscription to a real-time data stream.
 * It is [AutoCloseable], allowing it to be used in `use` blocks for automatic resource management.
 *
 * Example usage:
 * ```kotlin
 * db.from<Event>().stream().use { subscription ->
 * // The stream is active inside this block.
 * println("Listening for events...")
 * Thread.sleep(10000)
 * // subscription.close() is called automatically when the block exits.
 * }
 * println("Stream closed.")
 * ```
 */
interface IStreamSubscription : AutoCloseable {
    /** Stops the stream immediately without waiting for background tasks to complete. */
    fun cancel()

    /** Waits for the stream's background thread to finish processing and terminate. */
    fun join()

    /** A convenience method that cancels the stream and then waits for it to shut down completely. */
    fun cancelAndJoin()

    /** The last error that occurred on the stream, or `null` if it is running without errors. */
    val error: Throwable?
}

/**
 * A builder for performing cascading save or delete operations across related database tables.
 */
interface ICascadeBuilder {
    /**
     * Specifies the relationships to follow when performing the cascade operation.
     * @param relationships The names of the relationships to cascade through.
     * @return This builder for chaining.
     */
    fun cascade(vararg relationships: String): ICascadeBuilder

    /**
     * Saves a single entity or a list of entities, including any specified related entities.
     *
     * @param T The type of the entity being returned.
     * @param entityOrEntities A single entity object or a `List` of entities to save.
     * @return The saved entity or a list of saved entities.
     *
     * Example usage:
     * ```kotlin
     * val userWithPosts = User(
     * name = "John Doe",
     * posts = listOf(Post(title = "First Post"), Post(title = "Second Post"))
     * )
     * // Saves the user and all associated posts in one operation.
     * db.cascade("posts").save(userWithPosts)
     * ```
     */
    fun <T> save(entityOrEntities: Any): T

    /**
     * Deletes an entity by its primary key from the specified table.
     *
     * **Note:** The `inline reified` [delete] extension function is the preferred
     * way to call this, as it infers the table name from the type and is more type-safe.
     *
     * @param table The name of the table to delete from.
     * @param primaryKey The primary key of the entity to delete.
     * @return `true` if the deletion was successful, `false` otherwise.
     */
    fun delete(table: String, primaryKey: String): Boolean
}

/**
 * Deletes an entity by its primary key, inferring the table name from the reified type `T`.
 * This is the preferred method for deleting via cascade.
 *
 * @param T The type of the entity to delete.
 * @param primaryKey The primary key of the entity.
 * @return `true` if successful, `false` otherwise.
 *
 * Example usage:
 * ```kotlin
 * // Deletes a User with the given ID and any related entities specified in the cascade.
 * db.cascade("orders", "profile").delete<User>("user-primary-key-123")
 * ```
 */
inline fun <reified T> ICascadeBuilder.delete(primaryKey: Any) =
    this.delete(T::class.simpleName!!, primaryKey.toString())

/**
 * Wire representation used by core entity CRUD, query, and live-query routes.
 *
 * [MESSAGE_PACK] is the default recursive, schema-free entity protocol. [JSON] remains available
 * as an explicit compatibility mode. Document, schema, secret, and AI routes always use JSON.
 */
enum class EntityWireFormat {
    JSON,
    MESSAGE_PACK,
}

/**
 * Configuration options for initializing the Onyx database client.
 *
 * @property baseUrl The base URL of the Onyx API endpoint.
 * @property databaseId The unique identifier for the target database.
 * @property apiKey The API key for authentication.
 * @property apiSecret The API secret for authentication.
 * @property fetch An optional custom fetch implementation for making HTTP requests.
 * @property partition The default partition to use for all queries if not otherwise specified.
 * @property requestLoggingEnabled If `true`, logs HTTP request details.
 * @property responseLoggingEnabled If `true`, logs HTTP response details.
 * @property ttl The time-to-live in milliseconds for caching resolved credentials.
 * @property requestTimeoutMs Optional override for the non-streaming read timeout in milliseconds.
 * @property connectTimeoutMs Optional override for the socket connect timeout in milliseconds.
 * @property aiBaseUrl The base URL for AI/Chat API (defaults to https://ai.onyx.dev).
 * @property defaultModel The default AI model to use for chat completions (defaults to "onyx").
 * @property entityWireFormat Entity-route wire representation. MessagePack is the default.
 */
data class OnyxConfig(
    val baseUrl: String? = null,
    val databaseId: String? = null,
    val apiKey: String? = null,
    val apiSecret: String? = null,
    val fetch: FetchImpl? = null,
    val partition: String? = null,
    val requestLoggingEnabled: Boolean? = null,
    val responseLoggingEnabled: Boolean? = null,
    val ttl: Long? = null,
    val requestTimeoutMs: Int? = null,
    val connectTimeoutMs: Int? = null,
    val aiBaseUrl: String? = null,
    val defaultModel: String? = null,
    val entityWireFormat: EntityWireFormat = EntityWireFormat.MESSAGE_PACK,
)

/**
 * A minimal HTTP response interface to avoid dependencies on specific networking libraries.
 */
interface FetchResponse {
    val ok: Boolean
    val status: Int
    val statusText: String
    fun header(name: String): String?
    fun text(): String
    /** Raw response bytes. Override when using [EntityWireFormat.MESSAGE_PACK]. */
    fun bytes(): ByteArray = text().toByteArray(Charsets.UTF_8)
    val body: Any?
}

/**
 * Represents the parameters for an HTTP request.
 */
data class FetchInit(
    val method: String? = null,
    val headers: Map<String, String>? = null,
    val body: String? = null,
    /** Raw request body used for binary entity calls; JSON calls continue to use [body]. */
    val bodyBytes: ByteArray? = null,
) {
    /** Retains the original JVM constructor for existing custom-fetch adapters. */
    constructor(method: String?, headers: Map<String, String>?, body: String?) :
        this(method, headers, body, null)
}

/**
 * A typealias for the fetch function signature required by the SDK. This allows clients
 * to provide their own HTTP request implementation.
 */
typealias FetchImpl = (url: String, init: FetchInit?) -> FetchResponse

/**
 * The main interface for interacting with an Onyx database.
 * It provides methods for querying, saving, finding, and deleting data.
 *
 * @param Schema A marker type representing the database schema, used for type safety.
 */
interface IOnyxDatabase<Schema : Any> {
    /** AI chat and model discovery using the database credentials. */
    val ai: com.onyx.cloud.impl.OnyxAI
        get() = throw UnsupportedOperationException("This database implementation does not provide AI chat")

    /**
     * Starts a new query by selecting a set of fields.
     *
     * @param fields The fields to include in the query result. If empty, all fields are returned.
     * @return An [IQueryBuilder] to continue constructing the query.
     *
     * Example usage:
     * ```kotlin
     * // This query will only return the 'name' and 'email' fields for each user.
     * val userNamesAndEmails = db.select("name", "email").from<User>().list()
     * ```
     */
    fun select(vararg fields: String): IQueryBuilder

    /**
     * Starts a full-text search across all tables that support full-text querying.
     *
     * @param queryText The text to search for.
     * @param minScore The optional minimum match score filter.
     * @return An [IQueryBuilder] seeded with the full-text search criteria.
     *
     * Example usage:
     * ```kotlin
     * val results = db.search("storm warning", minScore = 0.42f).list<FullTextSearchResult>()
     * ```
     */
    fun search(queryText: String, minScore: Float? = null): IQueryBuilder

    /** Starts a high-level lexical, semantic-HNSW, or hybrid search across searchable tables. */
    fun search(queryText: String, options: SearchOptions): IQueryBuilder =
        select().search(queryText, options)

    /**
     * Starts a cascading operation to save or delete entities across specified relationships.
     *
     * @param relationships The names of the relationships to cascade through.
     * @return An [ICascadeBuilder] for performing the save or delete.
     *
     * Example usage:
     * ```kotlin
     * val user = User(...)
     * // Assuming 'orders' is a defined relationship for the User entity, this saves
     * // the user and all associated order objects.
     * db.cascade("orders").save(user)
     * ```
     */
    fun cascade(vararg relationships: String): ICascadeBuilder =
        CascadeBuilderImpl(this, relationships.toList())

    /**
     * Saves a single entity or a list of entities to a specified table.
     *
     * **Note:** The `inline reified` [save] extension function is the preferred
     * way to call this, as it infers the table name from the entity type and provides better type safety.
     *
     * @param T The type of the entity or entities being saved.
     * @param table The [KClass] of the entity, used to determine the table name.
     * @param entityOrEntities The single entity or `List` of entities to save.
     * @param options Additional options for the save operation.
     * @return The saved entity or list of entities, often including database-generated values like IDs.
     */
    fun <T> save(
        table: KClass<*>,
        entityOrEntities: T,
        options: SaveOptions? = null,
    ): T

    /**
     * Inserts one entity or a list without overwriting existing root identifiers in their partitions.
     * Returns HTTP 409 on duplicates. Batches are sequential, not atomic; cascade children use save.
     */
    fun <T> insert(table: KClass<*>, entityOrEntities: T, options: SaveOptions? = null): T

    /**
     * Retrieves a single entity by its primary key from a specified table.
     *
     * **Note:** The `inline reified` [findById] extension function is the preferred
     * way to call this, as it infers the table name and return type automatically.
     *
     * @param T The expected type of the entity.
     * @param table The [KClass] of the entity to determine the table name.
     * @param primaryKey The primary key of the entity to find.
     * @param options Additional options for the find operation.
     * @return The found entity of type `T`, or `null` if it does not exist.
     */
    fun <T> findById(
        table: KClass<*>,
        primaryKey: Any,
        options: FindOptions? = null
    ): T?

    /**
     * Deletes an entity by its primary key from a specified table.
     *
     * **Note:** The `inline reified` [delete] extension function is the preferred
     * way to call this, as it infers the table name from the type.
     *
     * @param table The name of the table.
     * @param primaryKey The primary key of the entity to delete.
     * @param options Additional options for the delete operation.
     * @return `true` if the deletion was successful, `false` otherwise.
     */
    fun delete(
        table: String,
        primaryKey: String,
        options: DeleteOptions? = null
    ): Boolean

    /** Stores a document (e.g., a file blob) for later retrieval. */
    fun saveDocument(doc: OnyxDocument): OnyxDocument

    /** Fetches a previously saved document by its ID. */
    fun getDocument(documentId: String, options: DocumentOptions? = null): Any?

    /** Permanently removes a stored document. */
    fun deleteDocument(documentId: String): Any?

    /** Cancels all active streams associated with this database instance. Safe to call multiple times. */
    fun close()
}

// --- IOnyxDatabase Extension Functions ---

/**
 * Sets the target table for the query using a reified type parameter.
 * This provides a more convenient, type-safe way to specify the table name.
 *
 * @param T The entity class, whose simple name will be used as the table name.
 * @return The [IQueryBuilder] instance for chaining.
 *
 * Example usage:
 * ```kotlin
 * // The table name "User" is inferred from the User class
 * val userQuery = db.from<User>().where("age" gte 18).list()
 * ```
 */
inline fun <reified T> IOnyxDatabase<*>.from(): IQueryBuilder {
    return QueryBuilder(
        client = this as OnyxClient,
        type = T::class,
        table = T::class.simpleName!!,
    )
}

/**
 * Deletes an entity by its primary key, inferring the table name from the reified type `T`.
 * This is the preferred method for simple deletes.
 *
 * @param T The type of the entity to delete (and infer table name from).
 * @param primaryKey The primary key of the entity.
 * @return `true` if successful, `false` otherwise.
 *
 * Example usage:
 * ```kotlin
 * val success = db.delete<User>("user-primary-key-123")
 * if (success) {
 * println("User deleted.")
 * }
 * ```
 */
inline fun <reified T : Any> IOnyxDatabase<*>.delete(primaryKey: Any): Boolean =
    this.delete(T::class.simpleName!!, primaryKey.toString())

/**
 * Deletes an entity by its primary key from a specific partition, inferring the table name from `T`.
 *
 * @param T The type of the entity to delete (and infer table name from).
 * @param primaryKey The primary key of the entity.
 * @param partition The partition to delete from.
 * @return `true` if successful, `false` otherwise.
 *
 * Example usage:
 * ```kotlin
 * val success = db.deleteInPartition<User>("user-pk-456", "partition-A")
 * ```
 */
inline fun <reified T : Any> IOnyxDatabase<*>.deleteInPartition(primaryKey: Any, partition: Any): Boolean = this.delete(
    T::class.simpleName!!, primaryKey.toString(),
    DeleteOptions(partition = partition.toString())
)

/** Deletes an entity by its primary key from a specific table and partition. */
fun IOnyxDatabase<*>.deleteInPartition(table: String, primaryKey: Any, partition: Any): Boolean = this.delete(
    table, primaryKey.toString(),
    DeleteOptions(partition = partition.toString())
)

/**
 * Saves a single entity, inferring the table name from the entity's class.
 * This is the preferred method for saving single entities.
 *
 * @param T The type of the entity.
 * @param entity The entity to save.
 * @return The saved entity, potentially updated with database-generated values.
 *
 * Example usage:
 * ```kotlin
 * val newUser = User(name = "Jane Doe", email = "jane.doe@example.com")
 * val savedUser = db.save(newUser)
 * println("Saved user with ID: ${savedUser.id}")
 * ```
 */
inline fun <reified T : Any> IOnyxDatabase<*>.save(entity: T): T = this.save(T::class, entity)

/** Inserts a new entity, inferring the table from its type. */
inline fun <reified T : Any> IOnyxDatabase<*>.insert(entity: T): T = this.insert(T::class, entity)


/**
 * Saves a list of entities in batches to improve performance and avoid request size limits.
 *
 * @param T The type of the entities.
 * @param entities The list of entities to save.
 * @param batchSize The number of entities to include in each batch request.
 *
 * Example usage:
 * ```kotlin
 * val newUsers = listOf(
 * User(name = "User A"),
 * User(name = "User B")
 * )
 * db.batchSave(newUsers, batchSize = 100)
 * ```
 */
inline fun <reified T : Any> IOnyxDatabase<*>.batchSave(entities: List<T>, batchSize: Int = 1000) {
    entities.chunked(batchSize).forEach { chunk ->
        if (chunk.isNotEmpty()) this.save(T::class, chunk)
    }
}

/**
 * Finds an entity by its primary key, inferring the table name from the reified type `T`.
 * This is the preferred method for finding by ID.
 *
 * @param T The expected result type (and infer table name from).
 * @param id The primary key value.
 * @return The found entity, or `null`.
 *
 * Example usage:
 * ```kotlin
 * val user = db.findById<User>("user-id-789")
 * user?.let { println("Found user: ${it.name}") }
 * ```
 */
inline fun <reified T : Any> IOnyxDatabase<*>.findById(id: Any): T? = findById(T::class, id.toString())

/**
 * Finds an entity by its primary key within a specific partition, inferring the table name from `T`.
 *
 * @param T The expected result type (and infer table name from).
 * @param primaryKey The primary key value.
 * @param partition The partition to search within.
 * @return The found entity, or `null`.
 *
 * Example usage:
 * ```kotlin
 * val product: Product? = db.findByIdInPartition<Product>(
 * primaryKey = "prod-id-123",
 * partition = "electronics"
 * )
 * ```
 */
inline fun <reified T : Any> IOnyxDatabase<*>.findByIdInPartition(primaryKey: String, partition: String): T? =
    findById(T::class, primaryKey, FindOptions(partition = partition))

// --- Operation-specific Option classes ---

/** @property relationships A list of relationship names to include in a cascading save. */
data class SaveOptions(val relationships: List<String>? = null)

/**
 * @property partition The specific partition to search within.
 * @property resolvers A list of related values to resolve and include in the result.
 */
data class FindOptions(val partition: String? = null, val resolvers: List<String>? = null)

/**
 * @property partition The partition containing the entity to be deleted.
 * @property relationships A list of relationship names to include in a cascading delete.
 */
data class DeleteOptions(val partition: String? = null, val relationships: List<String>? = null)

/**
 * @property width The desired width for image documents (the system will attempt to resize).
 * @property height The desired height for image documents.
 */
data class DocumentOptions(val width: Int? = null, val height: Int? = null)

/**
 * A facade for creating and managing database client instances.
 */
interface OnyxFacade {
    /**
     * Initializes and returns a new database client with the specified configuration.
     *
     * @param baseUrl Onyx Cloud database endpoint defaulted to onyx cloud api
     * @param databaseId Database identifier for the database in which you want to connect to
     * @param apiSecret Database ApiKey secret
     * @param apiKey Database ApiKey key
     */
    fun init(
        baseUrl: String = "https://api.onyx.dev",
        databaseId: String,
        apiKey: String,
        apiSecret: String
    ): IOnyxDatabase<Any>

    /**
     * Initializes and returns a new database client with the specified configuration.
     *
     * @param Schema A marker type representing the database schema.
     * @param config The [OnyxConfig] settings for the database connection.
     * @return An initialized [IOnyxDatabase] client.
     */
    fun <Schema : Any> init(config: OnyxConfig? = null): IOnyxDatabase<Schema>

    /**
     * Clears any cached configuration or credentials. The next call to [init] will
     * re-resolve all settings.
     */
    fun clearCacheConfig()
}

// --- Query Condition and Sort Helpers ---

/** Creates an ascending sort instruction for a given field. */
fun asc(field: String): Sort = Sort(field, SortOrder.ASC)

/** Creates a descending sort instruction for a given field. */
fun desc(field: String): Sort = Sort(field, SortOrder.DESC)

/** Creates an equality (`=`) condition. */
infix fun String.eq(value: Any?): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.EQUAL, value))

/** Creates an inequality (`!=`) condition. */
infix fun String.neq(value: Any?): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_EQUAL, value))

/** Creates an `IN (...)` condition. */
infix fun String.inOp(values: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.IN, values))

/** Creates a `NOT IN (...)` condition. */
infix fun String.notIn(values: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_IN, values))

/** Creates a `BETWEEN x AND y` condition using a [Pair]. */
infix fun <T : Any> String.between(bounds: Pair<T, T>): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.BETWEEN, listOf(bounds.first, bounds.second)))

/** Creates a `BETWEEN x AND y` condition using two arguments. */
fun <T : Any> String.between(from: T, to: T): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.BETWEEN, listOf(from, to)))

/** Creates a `NOT BETWEEN x AND y` condition using a [Pair]. */
infix fun <T : Any> String.notBetween(bounds: Pair<T, T>): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_BETWEEN, listOf(bounds.first, bounds.second)))

/** Creates a `NOT BETWEEN x AND y` condition using two arguments. */
fun <T : Any> String.notBetween(from: T, to: T): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_BETWEEN, listOf(from, to)))

/** Creates a greater than (`>`) condition. */
infix fun String.gt(value: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.GREATER_THAN, value))

/** Creates a greater than or equal to (`>=`) condition. */
infix fun String.gte(value: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.GREATER_THAN_EQUAL, value))

/** Creates a less than (`<`) condition. */
infix fun String.lt(value: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.LESS_THAN, value))

/** Creates a less than or equal to (`<=`) condition. */
infix fun String.lte(value: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.LESS_THAN_EQUAL, value))

/** Creates a regular expression `MATCHES` condition. */
infix fun String.matches(regex: String): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.MATCHES, regex))

/** Creates a negative regular expression `NOT MATCHES` condition. */
infix fun String.notMatches(regex: String): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_MATCHES, regex))

/** Creates a `LIKE` condition (supports wildcards like `%` and `_`). */
infix fun String.like(pattern: String): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.LIKE, pattern))

/** Creates a `NOT LIKE` condition. */
infix fun String.notLike(pattern: String): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_LIKE, pattern))

/** Creates a `CONTAINS` condition (case-sensitive). */
infix fun String.contains(value: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.CONTAINS, value))

/** Creates a `CONTAINS` condition (case-insensitive). */
infix fun String.containsIgnoreCase(value: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.CONTAINS_IGNORE_CASE, value))

/** Creates a `NOT CONTAINS` condition (case-sensitive). */
infix fun String.notContains(value: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_CONTAINS, value))

/** Creates a `NOT CONTAINS` condition (case-insensitive). */
infix fun String.notContainsIgnoreCase(value: Any): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_CONTAINS_IGNORE_CASE, value))

/** Creates a `STARTS WITH` condition. */
infix fun String.startsWith(prefix: String): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.STARTS_WITH, prefix))

/** Creates a `NOT STARTS WITH` condition. */
infix fun String.notStartsWith(prefix: String): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_STARTS_WITH, prefix))

/** Creates an `IS NULL` condition. */
fun String.isNull(): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.IS_NULL, null))

/** Creates an `IS NOT NULL` condition. */
fun String.notNull(): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(this, QueryCriteriaOperator.NOT_NULL, null))

// --- Aggregation and Transform Function Helpers ---

/** Helper to create an `avg(attribute)` string for use in `select` clauses. */
fun avg(attribute: String): String = "avg($attribute)"

/** Helper to create a `sum(attribute)` string for use in `select` clauses. */
fun sum(attribute: String): String = "sum($attribute)"

/** Helper to create a `count(attribute)` string for use in `select` clauses. */
fun count(attribute: String): String = "count($attribute)"

/** Helper to create a `min(attribute)` string for use in `select` clauses. */
fun min(attribute: String): String = "min($attribute)"

/** Helper to create a `max(attribute)` string for use in `select` clauses. */
fun max(attribute: String): String = "max($attribute)"

/** Helper to create a `std(attribute)` string for use in `select` clauses. */
fun std(attribute: String): String = "std($attribute)"

/** Helper to create a `variance(attribute)` string for use in `select` clauses. */
fun variance(attribute: String): String = "variance($attribute)"

/** Helper to create a `median(attribute)` string for use in `select` clauses. */
fun median(attribute: String): String = "median($attribute)"

/** Helper to create an `upper(attribute)` string for transforming text to uppercase. */
fun upper(attribute: String): String = "upper($attribute)"

/** Helper to create a `lower(attribute)` string for transforming text to lowercase. */
fun lower(attribute: String): String = "lower($attribute)"

/** Helper to create a `substring(attribute, from, length)` string. */
fun substring(attribute: String, from: Int, length: Int): String =
    "substring($attribute,$from,$length)"

/** Helper to create a `replace(attribute, pattern, replacement)` string. */
fun replace(attribute: String, pattern: String, replacement: String): String =
    "replace($attribute,$pattern,$replacement)"

/** Helper to create a `percentile(attribute, p)` string for statistical analysis. */
fun percentile(attribute: String, p: Number): String = "percentile($attribute,$p)"

/**
 * Creates a full-text search criteria for use in query conditions.
 *
 * @param queryText The text to search for.
 * @param minScore The minimum score required for a match (optional).
 * @return An [IConditionBuilder] that can be used in query conditions.
 */
fun search(queryText: String, minScore: Float? = null): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(FULL_TEXT_ATTRIBUTE, QueryCriteriaOperator.MATCHES, FullTextQuery(queryText, minScore)))

/** Creates a semantic or hybrid search criterion for composition with ordinary filters. */
fun search(searchQuery: VectorSearchQuery): IConditionBuilder =
    ConditionBuilderImpl(QueryCriteria(FULL_TEXT_ATTRIBUTE, QueryCriteriaOperator.MATCHES, searchQuery))

/** Creates a composable high-level lexical, semantic-HNSW, or hybrid search criterion. */
fun search(queryText: String, options: SearchOptions): IConditionBuilder =
    ConditionBuilderImpl(
        QueryCriteria(
            FULL_TEXT_ATTRIBUTE,
            QueryCriteriaOperator.SEARCH,
            SearchQuery(queryText, options),
        )
    )

/** Creates the sole root condition for physically bounded lexical search admission. */
fun approximateSearch(searchQuery: VectorSearchQuery): IConditionBuilder {
    require(!searchQuery.text.isNullOrBlank() && searchQuery.semantic == null) {
        "SEARCH_CANDIDATES supports text-only VectorSearchQuery values"
    }
    return ConditionBuilderImpl(
        QueryCriteria(
            FULL_TEXT_ATTRIBUTE,
            QueryCriteriaOperator.SEARCH_CANDIDATES,
            searchQuery
        )
    )
}

/** Convenience condition for physically bounded lexical search admission. */
fun approximateSearch(
    queryText: String,
    minScore: Float? = null,
    maxCandidates: Int = 1_000,
    requireAllTerms: Boolean = true
): IConditionBuilder = approximateSearch(
    VectorSearchQuery(
        text = queryText,
        minScore = minScore,
        maxCandidates = maxCandidates,
        requireAllTerms = requireAllTerms
    )
)

/** Creates a bounded secondary-index admission condition composable through non-negated `AND`. */
fun approximateCandidates(
    attribute: String,
    candidateQuery: ApproximateIndexCandidateQuery
): IConditionBuilder = ConditionBuilderImpl(
    QueryCriteria(attribute, QueryCriteriaOperator.CANDIDATES, candidateQuery)
)

/** Creates a bounded `EQUAL`-style candidate condition. */
fun approximateCandidates(
    attribute: String,
    value: Any,
    maxCandidates: Int = DEFAULT_APPROXIMATE_INDEX_CANDIDATES
): IConditionBuilder = approximateCandidates(
    attribute,
    ApproximateIndexCandidateQuery(value, maxCandidates)
)

/** Creates a bounded `IN`-style candidate condition with one shared visit budget. */
fun approximateCandidates(
    attribute: String,
    values: Collection<Any>,
    maxCandidates: Int = DEFAULT_APPROXIMATE_INDEX_CANDIDATES
): IConditionBuilder = approximateCandidates(
    attribute,
    ApproximateIndexCandidateQuery(values.toList(), maxCandidates)
)

/** Convenience condition for a semantic-only bounded search. */
fun search(
    signature: SemanticVectorSignature,
    minScore: Float? = null,
    nearbyBucketRadius: Int = 1,
    maxCandidates: Int = 1_000
): IConditionBuilder = search(
    VectorSearchQuery(
        semantic = signature,
        minScore = minScore,
        nearbyBucketRadius = nearbyBucketRadius,
        maxCandidates = maxCandidates
    )
)

/**
 * Adds a full-text search criteria to an existing condition builder using a logical `AND`.
 *
 * @param queryText The text to search for.
 * @param minScore The minimum score required for a match (optional).
 * @return The updated [IConditionBuilder] for further chaining.
 */
fun IConditionBuilder.search(queryText: String, minScore: Float? = null): IConditionBuilder =
    and(QueryCriteria(FULL_TEXT_ATTRIBUTE, QueryCriteriaOperator.MATCHES, FullTextQuery(queryText, minScore)))

/** Adds a semantic or hybrid search criterion using logical `AND`. */
fun IConditionBuilder.search(searchQuery: VectorSearchQuery): IConditionBuilder =
    and(QueryCriteria(FULL_TEXT_ATTRIBUTE, QueryCriteriaOperator.MATCHES, searchQuery))

/** Adds a high-level lexical, semantic-HNSW, or hybrid search criterion using logical `AND`. */
fun IConditionBuilder.search(queryText: String, options: SearchOptions): IConditionBuilder =
    and(
        QueryCriteria(
            FULL_TEXT_ATTRIBUTE,
            QueryCriteriaOperator.SEARCH,
            SearchQuery(queryText, options),
        )
    )

/** Adds a semantic-only bounded search criterion using logical `AND`. */
fun IConditionBuilder.search(
    signature: SemanticVectorSignature,
    minScore: Float? = null,
    nearbyBucketRadius: Int = 1,
    maxCandidates: Int = 1_000
): IConditionBuilder = search(
    VectorSearchQuery(
        semantic = signature,
        minScore = minScore,
        nearbyBucketRadius = nearbyBucketRadius,
        maxCandidates = maxCandidates
    )
)

/**
 * Result returned from a full-text search across one or more tables.
 *
 * @property id The unique identifier of the entity.
 * @property entityType The class of the entity type.
 * @property entity The actual entity object.
 * @property score Normalized relevance score for high-level search results, when available.
 */
data class FullTextSearchResult @JvmOverloads constructor(
    val id: Any?,
    val entityType: String,
    val entity: Map<String, Any?>,
    val score: Float? = null,
)
