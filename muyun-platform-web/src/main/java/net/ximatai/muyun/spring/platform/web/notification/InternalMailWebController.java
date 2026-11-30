package net.ximatai.muyun.spring.platform.web.notification;

import jakarta.servlet.http.HttpServletResponse;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.platform.ActionAccessMode;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.platform.notification.mail.InternalMailModule;
import net.ximatai.muyun.spring.platform.notification.mail.InternalMailService;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.RichTextImageResponse;
import org.springframework.http.ResponseEntity;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.platform.web.PlatformStaticActionDeclaration;
import net.ximatai.muyun.spring.web.WebListResponse;
import net.ximatai.muyun.spring.web.WebPageRequest;
import net.ximatai.muyun.spring.web.WebPageResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.io.InputStream;
import java.util.List;
import java.util.Locale;

import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.*;

@RestController
@RequestMapping("/" + InternalMailModule.ALIAS)
@PlatformStaticActionDeclaration(module = InternalMailModule.ALIAS)
@PlatformMenu(parent = PlatformMenuGroups.BUSINESS_SUPPORT, title = "站内信", order = 30,
        accessMode = ActionAccessMode.LOGIN_REQUIRED)
public class InternalMailWebController {
    private final InternalMailService mail;

    public InternalMailWebController(InternalMailService mail) {
        this.mail = mail;
    }

    @GetMapping("/count")
    @CustomActionEndpoint(value = "count", title = "统计我的未读站内信", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public MailCount count() {
        return new MailCount(mail.unreadCount());
    }

    @GetMapping("/preview")
    @CustomActionEndpoint(value = "preview", title = "查看我的未读站内信摘要", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public WebListResponse<Summary> preview() {
        return new WebListResponse<>(mail.preview());
    }

    @PostMapping("/{box}/page")
    @CustomActionEndpoint(value = "page", title = "查看我的站内信列表", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public WebPageResponse<Summary> list(@PathVariable String box, @RequestBody(required = false) WebPageRequest page) {
        return WebPageResponse.from(mail.list(box(box), normalize(page)));
    }

    @PostMapping("/recipients/query")
    @CustomActionEndpoint(value = "recipientCandidates", title = "选择站内信收件人", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public WebPageResponse<Account> candidates(@RequestBody CandidatesRequest request) {
        return WebPageResponse.from(mail.candidates(request.keyword(), request.ids(), normalize(request.page())));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @CustomActionEndpoint(value = "send", title = "发送站内信", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public Created send(@RequestBody InternalMailService.SendRequest request) {
        return new Created(mail.send(request));
    }

    @PostMapping("/{box}/{id}/open")
    @CustomActionEndpoint(value = "open", title = "打开站内信", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public Detail open(@PathVariable String box, @PathVariable String id,
                       @RequestParam(defaultValue = "false") boolean richText,
                       @RequestParam(defaultValue = "0") int richTextVersion, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return mail.open(id, box(box), richTextVersion >= 2 ? 2 : richText ? 1 : 0);
    }

    @PostMapping(value = "/rich-text-images", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @CustomActionEndpoint(value = "uploadBodyImage", title = "上传正文图片", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public Created uploadImage(@RequestParam String draftId, @RequestParam(required = false) String mailId,
                               @RequestParam(required = false) String box,
                               @RequestParam(defaultValue = "false") boolean revision, InputStream stream) {
        return new Created(mail.uploadImage(draftId, mailId, box == null ? null : box(box), revision, stream));
    }

    @GetMapping("/rich-text-images/pending/{draftId}/{fileId}")
    @CustomActionEndpoint(value = "readDraftImage", title = "查看草稿图片", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public ResponseEntity<byte[]> pendingImage(@PathVariable String draftId, @PathVariable String fileId,
                                               @RequestParam(required = false) String replyTo) {
        return RichTextImageResponse.from(mail.pendingImage(draftId, replyTo, fileId));
    }

    @GetMapping("/{box}/{id}/rich-text-images/{fileId}")
    @CustomActionEndpoint(value = "readBodyImage", title = "查看正文图片", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public ResponseEntity<byte[]> attachedImage(@PathVariable String box, @PathVariable String id,
                                                @PathVariable String fileId, @RequestParam(required = false) String replyId) {
        return RichTextImageResponse.from(mail.attachedImage(id, box(box), replyId, fileId));
    }

    @PostMapping("/inbox/{id}/acknowledge")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @CustomActionEndpoint(value = "acknowledge", title = "签收站内信", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public void acknowledge(@PathVariable String id) {
        mail.acknowledge(id);
    }

    @PostMapping("/{box}/{id}/replies")
    @ResponseStatus(HttpStatus.CREATED)
    @CustomActionEndpoint(value = "reply", title = "回复站内信", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public Created reply(@PathVariable String box, @PathVariable String id, @RequestBody ReplyRequest request) {
        return new Created(mail.reply(id, box(box), request.body(), request.requestId(), request.bodyFormat()));
    }

    @PatchMapping("/sent/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @CustomActionEndpoint(value = "revise", title = "修改站内信", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public void revise(@PathVariable String id, @RequestBody RevisionRequest request) {
        mail.revise(id, request.subject(), request.body(), request.bodyFormat());
    }

    @PostMapping("/sent/{id}/recall")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @CustomActionEndpoint(value = "recall", title = "撤回站内信", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public void recall(@PathVariable String id) {
        mail.recall(id);
    }

    @DeleteMapping("/{box}/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @CustomActionEndpoint(value = "remove", title = "删除我的站内信记录", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public void remove(@PathVariable String box, @PathVariable String id) {
        mail.remove(id, box(box));
    }

    private static PageRequest normalize(WebPageRequest page) {
        var request = page == null ? WebPageRequest.DEFAULT : page;
        return PageRequest.of(request.pageNum(), Math.min(request.pageSize(), 100));
    }

    private static Box box(String value) {
        return Box.valueOf(value.toUpperCase(Locale.ROOT));
    }

    public record MailCount(long count) {}
    public record CandidatesRequest(String keyword, List<String> ids, WebPageRequest page) {}
    public record Created(String id) {}
    public record ReplyRequest(String body, String requestId, String bodyFormat) {}
    public record RevisionRequest(String subject, String body, String bodyFormat) {}
}
