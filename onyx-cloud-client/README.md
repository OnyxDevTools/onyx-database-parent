# onyx-cloud-client (Kotlin/JVM)

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](../LICENSE)
[![Maven Central](https://img.shields.io/maven-central/v/dev.onyx/onyx-cloud-client.svg)](https://central.sonatype.com/artifact/dev.onyx/onyx-cloud-client)

Kotlin/JVM client SDK for **Onyx Cloud Database** — a typed, builder-pattern API for querying and persisting data in Onyx. Includes:

- A fluent query builder with type-safe condition helpers
- Credential resolution (explicit config → env → config file chain → home profile)
- Pagination and streaming support for real-time data
- Cascade operations for managing relationships
- AI/Chat API (ChatGPT-compatible)
- Schema API for managing database schemas
- Secrets API for secure credential storage
- Document storage for binary assets
- Vector-managed whole-record lexical, semantic, and hybrid search with structured filters

- **Website:** https://onyx.dev/
- **Cloud Console:** https://cloud.onyx.dev
- **Docs hub:** https://onyx.dev/documentation/
- **Cloud API docs:** https://onyx.dev/documentation/api-documentation/

---

## Getting started (Cloud ➜ keys ➜ connect)

1. **Sign up & create resources** at **https://cloud.onyx.dev**  
   Create an **Organization**, then a **Database**, define your **Schema** (e.g., `User`, `Role`, `Permission`), and create **API Keys**.

2. **Note your connection parameters**:
   You will need to setup an apiKey to connect to your database in the onyx console at <https://cloud.onyx.dev>. After creating the apiKey, you can download the `onyx-database.json`. Save it to the `config` folder.
   
   The SDK uses a config resolution chain. A recommended layout is:
   ```
   your-project/
   ├── config/
   │   └── onyx-database.json
   └── src/
   ```

3. **Add the SDK** to your project (see [Install](#install)).

4. **Initialize the client** (see [Initialize the client](#initialize-the-client)).

> Supports **Java 17+** and **Kotlin 1.9+**.

---

## Install

Use JDK 23. If 4.2.12 is unavailable from your Maven mirror, download
[`onyx-cloud-client-4.2.12-maven.zip`](https://github.com/OnyxDevTools/onyx-database-parent/releases/download/onyx-cloud-client-4.2.12/onyx-cloud-client-4.2.12-maven.zip)
from the client release and unzip it in your project. In Gradle, add the extracted
repository alongside Maven Central for the client and its dependencies.

```kotlin
repositories {
    maven { url = uri("onyx-client-maven") }
    mavenCentral()
}
```

### Gradle (Kotlin DSL)

```kotlin
dependencies {
    implementation("dev.onyx:onyx-cloud-client:4.2.12")
}
```

### Gradle (Groovy)

```groovy
dependencies {
    implementation 'dev.onyx:onyx-cloud-client:4.2.12'
}
```

### Maven

```xml
<dependency>
    <groupId>dev.onyx</groupId>
    <artifactId>onyx-cloud-client</artifactId>
    <version>4.2.12</version>
</dependency>
```

---

## Initialize the client

This SDK resolves credentials automatically using the chain:

**explicit config → environment variables → `ONYX_CONFIG_PATH` file → project config file → home profile**

Call `onyx.init()` to use the automatic resolution, or pass credentials directly.

### Option A) Config files (recommended)

Create a project config file:

- `./config/onyx-database.json` (recommended layout), or
- `./onyx-database.json` (repo root)

Example: `config/onyx-database.json`

```json
{
  "databaseId": "YOUR_DATABASE_ID",
  "baseUrl": "https://api.onyx.dev",
  "aiBaseUrl": "https://ai.onyx.dev",
  "defaultModel": "onyx",
  "apiKey": "YOUR_API_KEY",
  "apiSecret": "YOUR_API_SECRET"
}
```

Then initialize:

```kotlin
import com.onyx.cloud.api.onyx

val db = onyx.init<Any>()  // resolves config via the standard chain
```

### Option B) Environment variables

Set the following environment variables:

- `ONYX_DATABASE_ID`
- `ONYX_DATABASE_BASE_URL` (defaults to `https://api.onyx.dev`)
- `ONYX_DATABASE_API_KEY`
- `ONYX_DATABASE_API_SECRET`
- `ONYX_AI_BASE_URL` (defaults to `https://ai.onyx.dev`)
- `ONYX_DEFAULT_MODEL` (defaults to `onyx`)
- `ONYX_PARTITION` (optional default partition)
- `ONYX_DEBUG` (set to `true` for request/response logging)

```kotlin
import com.onyx.cloud.api.onyx

val db = onyx.init<Any>()
```

### Option C) Explicit config (direct)

```kotlin
import com.onyx.cloud.api.onyx
import com.onyx.cloud.api.OnyxConfig
import com.onyx.cloud.api.EntityWireFormat

val db = onyx.init<Any>(OnyxConfig(
    baseUrl = "https://api.onyx.dev",
    databaseId = "YOUR_DATABASE_ID",
    apiKey = "YOUR_API_KEY",
    apiSecret = "YOUR_API_SECRET",
    partition = "tenantA",                // optional default partition
    requestLoggingEnabled = true,         // optional request logging
    responseLoggingEnabled = true,        // optional response logging
    entityWireFormat = EntityWireFormat.JSON, // optional compatibility override; defaults to MESSAGE_PACK
    aiBaseUrl = "https://ai.onyx.dev",    // optional AI endpoint
    defaultModel = "onyx"                 // optional default model
))
```

### Option D) Simple direct initialization

```kotlin
import com.onyx.cloud.api.onyx

val db = onyx.init(
    baseUrl = "https://api.onyx.dev",
    databaseId = "YOUR_DATABASE_ID",
    apiKey = "YOUR_API_KEY",
    apiSecret = "YOUR_API_SECRET"
)
```

#### Configuration options

| Parameter | Description |
|-----------|-------------|
| `baseUrl` | Onyx API endpoint (defaults to `https://api.onyx.dev`) |
| `databaseId` | Your database identifier |
| `apiKey` | API key for authentication |
| `apiSecret` | API secret for authentication |
| `partition` | Default partition for queries |
| `requestLoggingEnabled` | Log HTTP requests (sensitive headers redacted) |
| `responseLoggingEnabled` | Log HTTP responses |
| `requestTimeoutMs` | Non-streaming read timeout (default: 120,000ms) |
| `connectTimeoutMs` | Socket connect timeout (default: 30,000ms) |
| `entityWireFormat` | `MESSAGE_PACK` (default) or explicit `JSON` compatibility mode for entity routes |
| `aiBaseUrl` | AI API endpoint (defaults to `https://ai.onyx.dev`) |
| `defaultModel` | Default AI model (defaults to `onyx`) |

### Binary entity protocol

Entity save/find/delete, select/count/update/delete queries, and live-query streams use the registered
`application/vnd.msgpack` media type by default. Set `entityWireFormat = EntityWireFormat.JSON` only
when connecting to a deployment that still requires the legacy entity representation. Documents,
schemas, secrets, and AI/model APIs always remain JSON.

The representation is schema-free and recursive like JSON. Its portable v1 profile supports null,
booleans, signed 64-bit integers, finite floating-point values, UTF-8 strings, arrays, and string-keyed
maps; dates are ISO-8601 strings. Binary blobs, MessagePack extensions, non-string map keys, malformed
UTF-8, and values beyond the safety limits are rejected.

The client sends `Accept: application/vnd.msgpack, application/json;q=0.9` and decodes each response
according to its actual `Content-Type`, so JSON errors and transitional JSON success responses remain
readable. It never retries a mutating binary request automatically. Live streams contain concatenated
self-delimiting MessagePack values; the SDK skips the initial nil flush frame.

Custom `fetch` adapters can support binary calls through `FetchInit.bodyBytes` and
`FetchResponse.bytes()`. Existing JSON-only adapters remain source-compatible.

Run the focused interoperability, transport, packet-size, and codec timing checks with:

```shell
./gradlew :onyx-cloud-client:test \
  --tests com.onyx.cloud.extensions.EntityMessagePackTest \
  --tests com.onyx.cloud.EntityMessagePackTransportTest
```

#### Debug mode

Setting `ONYX_DEBUG=true` enables both request/response logging and also logs which credential source was used.

---

## Use Onyx AI (ChatGPT-compatible)

Onyx AI shares the same key/secret as the database client. Use `db.ai` for chat, models, and script approvals; `db.chat("...")` provides a shorthand for quick completions.

```kotlin
import com.onyx.cloud.api.onyx
import com.onyx.cloud.impl.ChatRequest
import com.onyx.cloud.impl.ChatMessage

val db = onyx.init<Any>()

// Shorthand chat completion (returns first message content)
val quick = db.chat("Summarize last week's signups.")
println(quick)

// Full request via db.ai
val completion = db.ai.chat(ChatRequest(
    model = "tier:fast:codex",
    messages = listOf(ChatMessage("user", "Summarize last week's signups."))
))
println(completion.choices.first().message.content)

// Override shorthand defaults
val custom = db.chat(
    prompt = "List three colors.",
    model = "tier:fast:codex",
    role = "user",
    temperature = 0.2
)

// Models metadata
val models = db.ai.getModels()
println(models.data.map { it.id })
```

### Image chat

See the runnable [Kotlin](examples/Vision.kt) and [Java](examples/Vision.java) examples. Omit the argument for a public photo or supply a local JPEG path to send Base64. These message parts also work with `db.ai.chatStream`.

```kotlin
import com.onyx.cloud.api.onyx
import com.onyx.cloud.impl.ChatContentPart
import com.onyx.cloud.impl.ChatMessage
import com.onyx.cloud.impl.ChatRequest

val url = "https://raw.githubusercontent.com/pytorch/hub/master/images/dog.jpg"
// For local bytes use "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(bytes).
val message = ChatMessage("user", listOf(
    ChatContentPart.Text("Describe this photo."),
    ChatContentPart.ImageUrl(url, "auto")
))
val reply = onyx.init<Any>().ai.chat(ChatRequest("tier:fast:codex", listOf(message)))
println(reply.choices.first().message.content)
```

### Streaming chat

```kotlin
db.ai.chatStream(
    ChatRequest(
        model = "tier:fast:codex",
        messages = listOf(ChatMessage("user", "Draft an onboarding email."))
    )
) { chunk ->
    chunk.choices.firstOrNull()?.delta?.content?.let { 
        print(it)
    }
}
```

### Script mutation approvals

```kotlin
val approval = db.ai.requestScriptApproval("db.save({ 'table': 'User', 'id': '123' })")
if (approval.requiresApproval) {
    println("Approval needed: ${approval.findings}")
}
```

---

## Query helpers at a glance

Import condition and sort helpers:

```kotlin
import com.onyx.cloud.api.*
```

### Condition operators

| Helper | Description | Example |
|--------|-------------|---------|
| `eq` | Equal | `"status" eq "active"` |
| `neq` | Not equal | `"status" neq "deleted"` |
| `gt` | Greater than | `"age" gt 18` |
| `gte` | Greater than or equal | `"age" gte 21` |
| `lt` | Less than | `"price" lt 100` |
| `lte` | Less than or equal | `"score" lte 50` |
| `inOp` | In list | `"status" inOp listOf("active", "pending")` |
| `notIn` | Not in list | `"role" notIn listOf("guest")` |
| `between` | Range (inclusive) | `"age" between (18 to 65)` |
| `like` | Pattern match (SQL LIKE) | `"name" like "%john%"` |
| `notLike` | Pattern not match | `"email" notLike "%spam%"` |
| `contains` | Contains substring | `"email" contains "@example.com"` |
| `containsIgnoreCase` | Contains (case-insensitive) | `"name" containsIgnoreCase "john"` |
| `notContains` | Does not contain | `"tags" notContains "archived"` |
| `startsWith` | Starts with prefix | `"name" startsWith "Dr."` |
| `notStartsWith` | Does not start with | `"code" notStartsWith "TEST"` |
| `matches` | Regex match | `"phone" matches "\\d{3}-\\d{4}"` |
| `notMatches` | Regex not match | `"id" notMatches "temp_.*"` |
| `isNull()` | Is null | `"deletedAt".isNull()` |
| `notNull()` | Is not null | `"email".notNull()` |

### Sort helpers

```kotlin
asc("createdAt")   // Ascending order
desc("updatedAt")  // Descending order
```

### Aggregate functions (for select clauses)

```kotlin
import com.onyx.cloud.api.*

avg("price")           // Average
sum("quantity")        // Sum
count("id")            // Count
min("price")           // Minimum
max("price")           // Maximum
std("score")           // Standard deviation
variance("score")      // Variance
median("age")          // Median
percentile("score", 95) // Percentile
```

### String transform functions

```kotlin
upper("name")                          // Uppercase
lower("email")                         // Lowercase
substring("description", 0, 100)       // Substring
replace("text", "old", "new")          // Replace
```

---

## Usage examples

> The examples assume your schema has entities like `User`, `Product`, etc.

### 1) List (query & paging)

```kotlin
import com.onyx.cloud.api.*

// Fetch first 25 active users ordered by creation date
val page1 = db.from<User>()
    .where("status" eq "active")
    .and("email" contains "@example.com")
    .orderBy(asc("createdAt"))
    .pageSize(25)
    .list<User>()

// Process items on current page
page1.forEachOnPage { user -> println(user.name) }

// Fetch next page if available
page1.nextPage?.let { token ->
    val page2 = db.from<User>()
        .where("status" eq "active")
        .orderBy(asc("createdAt"))
        .pageSize(25)
        .nextPage(token)
        .list<User>()
}

// Or iterate through ALL pages automatically
page1.forEachAll { user ->
    println("Processing user: ${user.name}")
    true // return true to continue, false to stop
}
```

### 2) First or null

```kotlin
val maybeUser = db.from<User>()
    .where("email" eq "alice@example.com")
    .firstOrNull<User>()
```

### 3) Count

```kotlin
val activeCount = db.from<User>()
    .where("status" eq "active")
    .count()
```

### 4) Save (create/update)

```kotlin
// Save a single entity
val savedUser = db.save(User(
    id = "user_123",
    email = "alice@example.com",
    status = "active"
))

// Batch save multiple entities
db.batchSave(listOf(
    User(id = "user_124", email = "bob@example.com"),
    User(id = "user_125", email = "carol@example.com")
), batchSize = 500)
```

### 5) Find by ID

```kotlin
val user = db.findById<User>("user_123")

// With partition
val partitionedUser = db.findByIdInPartition<User>(
    primaryKey = "user_123",
    partition = "tenantA"
)
```

### 6) Delete (by primary key)

```kotlin
val success = db.delete<User>("user_123")

// With partition
db.deleteInPartition<User>("user_123", "tenantA")
```

### 7) Delete using query

```kotlin
val deletedCount = db.from<User>()
    .where("status" eq "inactive")
    .delete()
```

### 8) Update using query

```kotlin
val updatedCount = db.from<User>()
    .where("id" eq "user_123")
    .setUpdates("status" to "inactive", "updatedAt" to Date())
    .update()
```

### 9) Select specific fields

```kotlin
val userNamesAndEmails = db.select("name", "email")
    .from<User>()
    .where("status" eq "active")
    .list<HashMap<String, Any>>()
```

### 10) Aggregation with group by

```kotlin
val categoryStats = db.from<Product>()
    .select("category", avg("price"), count("id"))
    .groupBy("category")
    .list<HashMap<String, Any>>()
```

---

## Schema API

Manage database schemas programmatically.

```kotlin
// Get current schema
val schema = db.getSchema(tables = listOf("User", "Profile"))

// Get schema history
val history = db.getSchemaHistory()

// Validate a schema without publishing
val validation = db.validateSchema(mapOf(
    "revisionDescription" to "Add profile triggers",
    "entities" to listOf(
        mapOf(
            "name" to "Profile",
            "type" to "SEARCHABLE",
            // LEXICAL, SEMANTIC, or BOTH (the backward-compatible default)
            "searchSupport" to "BOTH",
            "identifier" to mapOf("name" to "id", "generator" to "UUID"),
            "attributes" to listOf(
                mapOf("name" to "id", "type" to "String", "isNullable" to false),
                mapOf("name" to "userId", "type" to "String", "isNullable" to false)
            )
        )
    )
))

// Update and publish schema
val result = db.updateSchema(
    schema = mapOf(
        "revisionDescription" to "Publish profile changes",
        "entities" to listOf(/* ... */)
    ),
    publish = true
)

// Diff local schema vs API
val diff = db.diffSchema(localSchema)
println("Added: ${diff.addedTables}")
println("Removed: ${diff.removedTables}")
println("Changed: ${diff.changedTables}")
```

`searchSupport` controls which indexes a `SEARCHABLE` entity maintains and
which high-level query modes it accepts. Omitted values retain the
backward-compatible `BOTH` behavior. Use `LEXICAL` for term matching,
`SEMANTIC` for embedding/HNSW retrieval, or `BOTH` for all three query modes,
including hybrid. It is ignored for ordinary entities.

---

## Secrets API

Store and retrieve secrets securely.

```kotlin
import com.onyx.cloud.impl.SecretInput

// List all secrets
val secrets = db.listSecrets()

// Get a secret by name
val secret = db.getSecret("api-key")
println(secret?.value)

// Create or update a secret
db.putSecret("api-key", SecretInput(
    value = "super-secret-value",
    purpose = "Access to external API"
))

// Delete a secret
db.deleteSecret("api-key")
```

---

## Cascade operations

Cascade operations allow saving or deleting entities along with their related data.

### Cascade save

```kotlin
val userWithPosts = User(
    id = "user_123",
    name = "John Doe",
    posts = listOf(
        Post(title = "First Post"),
        Post(title = "Second Post")
    )
)

// Saves user AND all associated posts
db.cascade("posts").save(userWithPosts)
```

### Cascade delete

```kotlin
// Deletes user and cascades to specified relationships
db.cascade("orders", "profile").delete<User>("user_123")
```

---

## Vector-managed record search

The legacy `.search(text, minScore)` overload performs normalized lexical queries across the
persisted fields of a vector-managed server entity. Its wire syntax is unchanged, and it composes
with ordinary equality, range, partition, and compound criteria.

On the server, the model extends `VectorManagedEntity` and declares entropy plus high-level search
support on `@Entity`. The requested positive entropy is rounded and bounded to 64, 128, 192, or 256
bits, then shared by structured features and semantic SimHash. `searchSupport` defaults to
`SearchSupport.BOTH`.

The server stores sparse term and structured-feature fingerprints rather than a dense embedding for each record. One inherited internal vector index routes all public scalar operators across numeric, date, character, Boolean, string, and enum fields; the normal query evaluator then verifies compound predicates before returning records. It never substitutes a full-table scan for an unroutable vector predicate. Application fields do not declare their own vector indexes.

### Table-specific search

```kotlin
val results = db.from<Article>()
    .search("storm warning", minScore = 0.5f)
    .list<Article>()
```

The legacy overload above remains exhaustive lexical search. For the bounded natural-language API,
the server entity declares its capabilities with `@Entity(searchSupport = ...)`:

```kotlin
@Entity(searchSupport = SearchSupport.BOTH) // BOTH is the default
class Article : VectorManagedEntity() {
    // ...
}
```

The cloud client then uses `SearchOptions` to make a typed request:

```kotlin
val lexical = db.from<Article>()
    .search(
        "how do i calculate cost per horse",
        SearchOptions(mode = SearchMode.LEXICAL, match = SearchMatch.ANY, minScore = 0.4f),
    )
    .list<Article>()

val semantic = db.from<Article>()
    .search(question, SearchOptions(mode = SearchMode.SEMANTIC))
    .list<Article>()

val both = db.from<Article>()
    .search(question, SearchOptions(mode = SearchMode.HYBRID))
    .list<Article>()
```

`SearchSupport.LEXICAL` accepts lexical requests, `SearchSupport.SEMANTIC` accepts semantic
requests, and `SearchSupport.BOTH` accepts lexical, semantic, and hybrid requests. The server rejects
a typed request outside the entity's declaration before doing provider or index work.

`SearchOptions()` defaults to hybrid/any/no minimum/1,000 candidates, matching the entity's default
`BOTH` support. High-level scores are in `0..1`, and hybrid requires at least two candidates. A
hybrid request is one `SEARCH` operation with one query embedding and one merged candidate pool, not
separate lexical and semantic requests. Semantic-capable entities require the database server to
configure a `SearchEmbeddingProvider`; the client never sends or selects a model. The provider
automatically embeds selected searchable fields once per save and query text once per semantic or
hybrid search. `LEXICAL` entities do not pay the embedding or automatic HNSW cost. Existing rows
must be explicitly re-saved to backfill embeddings.

High-level `SEARCH` is read-only, uses one bounded candidate pool before ordinary filters, and does
not support negation, live listeners, caching, or another full-text criterion. A direct query of a
partitioned table searches all of its current partitions by default. The server divides the single
`maxCandidates` budget deterministically, merges scores globally, and fails with an actionable
minimum when the budget cannot give every partition one lexical/semantic candidate or two hybrid
candidates. Use `.inPartition(...)` to constrain the search and spend the full budget there.
Cross-table high-level search covers only eligible unpartitioned tables for the requested mode.
Database-wide `.search(...)` therefore does not inherit a configured default partition;
table-scoped `.from(...)` queries still do.

### Cross-table search

```kotlin
val allResults = db.search("product engineer", minScore = 0.42f)
    .list<FullTextSearchResult>()

allResults.forEach { result ->
    println("Found ${result.entityType}: ${result.entity}")
}
```

### Combine search with filters

```kotlin
val filteredSearch = db.from<User>()
    .where(search("engineer", 0.5f))
    .and("status" eq "active")
    .list<User>()
```

Legacy `minScore` filters the server's candidate score; it is not a probability. Applications that
need the lower-level PCA/SimHash or caller-supplied HNSW contracts can still use
`VectorSearchQuery` or `HnswSearchQuery` and rerank returned content with their embedding model.

### Bounded index candidates

Pass `approximateCandidates(...)` to `where(...)`, just like `eq(...)`, to cap physical visits
across one or more values in an ordinary secondary index, then compose normal filters with `AND`:

```kotlin
val candidates = db.from<ChunkAttentionHash>()
    .inPartition(headRevisionId)
    .where(approximateCandidates("bucketId", neighboringBuckets, maxCandidates = 128))
    .and("active" eq true)
    .and("documentId" eq requestedDocumentId)
    .list<ChunkAttentionHash>()
```

The server admits the route once and evaluates the complete conjunction only over that bounded
set, regardless of call order. A query may contain one `CANDIDATES` condition; `OR` composition is
rejected because it could expand beyond the admission bound.
The builder-level `approximateCandidates(...)` method remains only as a deprecated compatibility
shortcut.

### Native HNSW candidates

Use `hnswCandidates(...)` when the server entity has been ingested with native HNSW vectors. The
calibration ID must identify the same embedding model and vector space used for the records.

```kotlin
val candidates = db.from<ChunkAttentionHash>()
    .hnswCandidates(
        HnswSearchQuery(
            calibrationId = embeddingSpaceId,
            vector = queryEmbedding,
            maxCandidates = 100,
            efSearch = 400,
            minScore = 0.2f,
        )
    )
    .inPartition(headRevisionId)
    .list<ChunkAttentionHash>()
```

`HNSW_CANDIDATES` is approximate admission and must be the positive, read-only, sole root
criterion. Partitioned entities require one concrete partition. Query vectors contain `1..16384`
finite values with a non-zero norm; `maxCandidates` is bounded to `1..5000`, `efSearch` must be
between `maxCandidates` and `20000`, and `minScore`, when present, is in `[-1, 1]`. Exactly rerank
the bounded candidates when full-precision query/document embeddings are available.

Rows written before native HNSW metadata was available are not HNSW-addressable. Re-embed and
reingest those rows; rebuilding the index cannot recover an embedding from a legacy fingerprint.

See [Vector-managed search](../docs/vector-managed-search.md) for automatic type encoding, entropy scaling, interval-tree predicates, semantic calibration, rebuild behavior, and the downstream reranking contract.

---

## Streaming (live changes)

Subscribe to real-time data changes using the streaming API.

```kotlin
val subscription = db.from<Message>()
    .where("chatRoomId" eq "room-42")
    .onItemAdded { message: Message -> 
        println("New message: ${message.text}") 
    }
    .onItemUpdated { message: Message -> 
        println("Edited: ${message.text}") 
    }
    .onItemDeleted { message: Message -> 
        println("Deleted: ${message.id}") 
    }
    .stream<Message>(includeQueryResults = true, keepAlive = true)

// Later, stop the stream
subscription.cancel()

// Or cancel and wait for cleanup
subscription.cancelAndJoin()

// Auto-close with use block
db.from<Event>().stream<Event>().use { stream ->
    // Stream is active inside this block
    Thread.sleep(10_000)
} // Automatically closed
```

---

## Documents API (binary assets)

Store and retrieve binary documents (images, files, etc.).

### Save a document

```kotlin
val doc = OnyxDocument(
    documentId = "logo.png",
    path = "/brand/logo.png",
    mimeType = "image/png",
    content = "iVBORw0KGgoAAA..."  // Base64 encoded
)
val savedDoc = db.saveDocument(doc)
```

### Retrieve a document

```kotlin
// Get with optional resizing for images
val image = db.getDocument("logo.png", DocumentOptions(width = 128, height = 128))
```

### Delete a document

```kotlin
db.deleteDocument("logo.png")
```

---

## Error handling

```kotlin
import com.onyx.cloud.exceptions.NotFoundException

try {
    val user = db.findById<User>("nonexistent")
} catch (e: NotFoundException) {
    println("User not found: ${e.message}")
} catch (e: IllegalStateException) {
    println("Config error: ${e.message}")
} catch (e: RuntimeException) {
    println("API error: ${e.message}")
}
```

---

## Connection handling

Calling `onyx.init()` returns a lightweight client. Configuration is resolved once and cached for a short TTL (configurable) to avoid repeated credential lookups. Use `onyx.clearCacheConfig()` to force re-resolution of credentials.

```kotlin
// Clear cached config (useful when credentials rotate)
onyx.clearCacheConfig()
```

---

## Cleanup

Close the client to cancel all active streams:

```kotlin
db.close()
```

---

## Related links

- Onyx website: https://onyx.dev/
- Cloud console: https://cloud.onyx.dev
- Docs hub: https://onyx.dev/documentation/
- Cloud API docs: https://onyx.dev/documentation/api-documentation/

---

## License

MIT © Onyx Dev Tools. See [LICENSE](../LICENSE).

---

> **Keywords:** Onyx Database Kotlin SDK, Onyx Cloud Database, Onyx NoSQL Graph Database client, Kotlin query builder, JVM database client, streaming, real-time data, cascade operations, AI chat, schema management

## Insert without overwriting

`insert` uses `POST /data/{databaseId}/{table}` (Onyx 4.2.9) and returns the new entity on `201 Created`. An identifier already present in the same partition returns HTTP `409` with the database exception message; the existing row is preserved. `save` continues to insert or update. Writes are not retried automatically.

```kotlin
import com.onyx.cloud.api.insert

val inserted = db.insert(Account(id = "acct_new", name = "Primary", balance = 0.0))
// Explicit table: db.insert(Account::class, account)
```

Arrays, where supported by the client, run sequentially and can partially complete before an error. Cascade children use save semantics. Inspect uncertain outcomes before retrying; never fall back to save to bypass a conflict.
