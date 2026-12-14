package com.onyx.cloud

import com.google.gson.JsonParser
import com.onyx.cloud.api.OnyxConfig
import com.onyx.cloud.api.onyx
import com.onyx.cloud.extensions.fromJson
import com.onyx.cloud.extensions.toJson
import com.onyx.cloud.impl.ChatContentPart
import com.onyx.cloud.impl.ChatMessage
import com.onyx.cloud.impl.ChatRequest
import com.onyx.cloud.impl.ModelInfo
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChatImageTest {
    @Test
    fun textClientsCompiledAgainstThePreviousReleaseCanStillCopyMessagesAndModels() {
        val text = ChatMessage("user", "hello")
        val model = ModelInfo("example", "model", 1, "onyx")
        val string = String::class.java
        val int = Int::class.javaPrimitiveType!!
        val long = Long::class.javaPrimitiveType!!
        val messageCopy = ChatMessage::class.java.getMethod(
            "copy\$default", ChatMessage::class.java, string, string, int, Any::class.java
        )
        assertEquals(ChatMessage("user", "new"), messageCopy.invoke(null, text, null, "new", 1, null))
        val modelCopy = ModelInfo::class.java.getMethod(
            "copy\$default", ModelInfo::class.java, string, string, long, string, int, Any::class.java
        )
        assertEquals(model, modelCopy.invoke(null, model, null, null, 0L, null, 15, null))
        for (key in listOf("owned_by", "ownedBy")) {
            val value = """{"id":"example","object":"model","created":1,"$key":"onyx"}"""
            assertEquals(model, value.fromJson<ModelInfo>())
        }
    }

    @Test
    fun imageChatAndStreamKeepOrderedPartsAndStringResponses() {
        MockWebServer().use { server ->
            server.start()
            val db = onyx.init<Any>(OnyxConfig(databaseId = "test", apiKey = "key", apiSecret = "secret",
                aiBaseUrl = server.url("/").toString()))
            val message = ChatMessage("user", listOf(
                ChatContentPart.Text("Describe."),
                ChatContentPart.ImageUrl("https://example.org/photo.jpg", "high"),
                ChatContentPart.ImageUrl("data:image/png;base64,AAAA")
            ))
            val request = ChatRequest("tier:fast:codex", listOf(ChatMessage("system", "Be brief."), message))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"A dog."}}]}"""))
            assertEquals("A dog.", db.ai.chat(request).choices.first().message.content)
            server.enqueue(MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":\"A dog.\"}}]}\n\ndata: [DONE]\n\n"))
            val chunks = mutableListOf<String?>()
            db.ai.chatStream(request) { chunks.add(it.choices.first().delta.content) }
            assertEquals("A dog.", chunks.single())
            repeat(2) {
                val sent = server.takeRequest()
                assertEquals("/v1/chat/completions", sent.path)
                val messages = JsonParser.parseString(sent.body.readUtf8()).asJsonObject["messages"].asJsonArray
                assertEquals("Be brief.", messages[0].asJsonObject["content"].asString)
                val parts = messages[1].asJsonObject["content"].asJsonArray
                assertEquals("Describe.", parts[0].asJsonObject["text"].asString)
                assertEquals("high", parts[1].asJsonObject["image_url"].asJsonObject["detail"].asString)
                assertEquals("data:image/png;base64,AAAA", parts[2].asJsonObject["image_url"].asJsonObject["url"].asString)
            }
            assertEquals(message, message.toJson().fromJson<ChatMessage>())
            assertFailsWith<IllegalArgumentException> { ChatContentPart.ImageUrl("https://example.org/a", "unknown") }
        }
    }
}
