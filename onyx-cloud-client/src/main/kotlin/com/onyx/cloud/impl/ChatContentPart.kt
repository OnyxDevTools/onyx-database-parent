package com.onyx.cloud.impl

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import java.lang.reflect.Type

/** Ordered parts of a user message. A URL may also be a Base64 image data URL. */
sealed interface ChatContentPart {
    data class Text(val text: String) : ChatContentPart
    data class ImageUrl @JvmOverloads constructor(val url: String, val detail: String? = null) : ChatContentPart {
        init {
            require(detail == null || detail in setOf("auto", "low", "high")) { "Invalid image detail" }
        }
    }
}

/** Keep text responses and legacy requests as strings on the wire. */
internal class ChatMessageAdapter : JsonSerializer<ChatMessage>, JsonDeserializer<ChatMessage> {
    override fun serialize(message: ChatMessage, type: Type, context: JsonSerializationContext) =
        JsonObject().apply {
            addProperty("role", message.role)
            if (message.parts == null) {
                addProperty("content", message.content)
            } else {
                add("content", context.serialize(message.parts.map { part ->
                    when (part) {
                        is ChatContentPart.Text -> mapOf("type" to "text", "text" to part.text)
                        is ChatContentPart.ImageUrl -> {
                            val image = mutableMapOf("url" to part.url)
                            part.detail?.let { image["detail"] = it }
                            mapOf("type" to "image_url", "image_url" to image)
                        }
                    }
                }))
            }
        }

    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): ChatMessage {
        val value = json.asJsonObject
        val role = value["role"].asString
        val content = value["content"]
        if (content == null || content.isJsonNull) return ChatMessage(role, "")
        if (!content.isJsonArray) return ChatMessage(role, content.asString)
        return ChatMessage(role, content.asJsonArray.map { item ->
            val part = item.asJsonObject
            when (part["type"].asString) {
                "text" -> ChatContentPart.Text(part["text"].asString)
                "image_url" -> part.getAsJsonObject("image_url").let {
                    ChatContentPart.ImageUrl(it["url"].asString, it["detail"]?.asString)
                }
                else -> throw JsonParseException("Unknown chat content part")
            }
        })
    }
}
