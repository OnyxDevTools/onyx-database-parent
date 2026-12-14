import com.onyx.cloud.api.PublicApiKt;
import com.onyx.cloud.impl.ChatContentPart;
import com.onyx.cloud.impl.ChatMessage;
import com.onyx.cloud.impl.ChatRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

public class Vision {
    public static void main(String[] args) throws Exception {
        String url = args.length == 0
            ? "https://raw.githubusercontent.com/pytorch/hub/master/images/dog.jpg"
            : "data:image/jpeg;base64," + Base64.getEncoder()
                .encodeToString(Files.readAllBytes(Path.of(args[0])));
        var db = PublicApiKt.getOnyx().init(null);
        var message = new ChatMessage("user", List.of(
            new ChatContentPart.Text("Describe the photo in one sentence."),
            new ChatContentPart.ImageUrl(url, "auto")
        ));
        var reply = db.getAi().chat(new ChatRequest("tier:fast:codex", List.of(message)));
        System.out.println(reply.getChoices().getFirst().getMessage().getContent());
    }
}
