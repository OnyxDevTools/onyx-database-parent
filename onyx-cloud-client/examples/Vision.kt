import com.onyx.cloud.api.onyx
import com.onyx.cloud.impl.ChatContentPart
import com.onyx.cloud.impl.ChatMessage
import com.onyx.cloud.impl.ChatRequest
import java.io.File
import java.util.Base64

fun main(args: Array<String>) {
    val url = args.firstOrNull()?.let {
        "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(File(it).readBytes())
    } ?: "https://raw.githubusercontent.com/pytorch/hub/master/images/dog.jpg"
    val db = onyx.init<Any>()
    val message = ChatMessage("user", listOf(
        ChatContentPart.Text("Describe the photo in one sentence."),
        ChatContentPart.ImageUrl(url, "auto")
    ))
    val reply = db.ai.chat(ChatRequest("tier:fast:codex", listOf(message)))
    println(reply.choices.first().message.content)
}
