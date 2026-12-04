package com.toady.web.app.operation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.toady.web.app.certify.dto.CertifyDTO;
import com.toady.web.app.certify.service.CertifyService;
import com.toady.web.app.push.PushMessage;
import com.toady.web.app.push.PushSubscriptions;
import com.toady.web.app.push.WebPushSender;
import com.toady.web.app.user.repository.UserRepository;
import com.toady.web.app.user.service.AccountService;
import com.toady.web.core.util.email.EmailDeliveryException;
import com.toady.web.core.util.email.MailGate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailException;
import org.springframework.web.bind.annotation.*;

/**
 * 관리자 사이트가 부르는 내부 API(전체·시험 푸시 발송, 인증 메일 다시 보내기, 탈퇴 처리 대행).
 * /internal/**은 같은 서버의 컨테이너끼리만 부를 수 있고(InternalPathFilter), 여기에 더해 관리자와 같은 토큰(ADMIN_API_TOKEN, 32자 이상)을 요구한다.
 * 토큰이 설정되지 않으면 모든 요청을 404로 돌려 기능이 꺼진 것과 같다.
 * 호출하는 쪽: toadyAdmin(관리자 사이트). 실제 처리는 PushSubscriptions·WebPushSender, CertifyService, AccountService에 맡긴다.
 */
// @RestController: JSON 응답 컨트롤러. @RequestMapping: 공통 주소 /internal/admin
@RestController
@RequestMapping("/internal/admin")
public class InternalAdminController {
    private static final Logger log = LoggerFactory.getLogger(InternalAdminController.class);
    /** 전체 발송은 하루 두 번까지(실수로 여러 번 보내 구독이 끊기지 않게). */
    static final int DAILY_BROADCASTS = 2;

    private final byte[] token;
    private final PushSubscriptions subscriptions;
    private final WebPushSender sender;
    private final ObjectMapper mapper;
    private final UserRepository users;
    private final CertifyService certify;
    private final AccountService accounts;
    private final DailyCounter counter;
    private final MailGate mailGate;

    // 생성자 주입. @Value로 받은 토큰이 32자 미만이면 null로 두어 모든 요청을 거부한다
    public InternalAdminController(
            @Value("${toady.admin.internal-token:}") String token,
            PushSubscriptions subscriptions,
            WebPushSender sender,
            ObjectMapper mapper,
            UserRepository users,
            CertifyService certify,
            AccountService accounts,
            DailyCounter counter,
            MailGate mailGate) {
        this.token = token == null || token.trim().length() < 32
                ? null
                : token.trim().getBytes(StandardCharsets.UTF_8);
        this.subscriptions = subscriptions;
        this.sender = sender;
        this.mapper = mapper;
        this.users = users;
        this.certify = certify;
        this.accounts = accounts;
        this.counter = counter;
        this.mailGate = mailGate;
    }

    // MessageDigest.isEqual: 글자를 하나씩 비교하다 일찍 끝나지 않는 비교. 응답 시간으로 토큰을 추측하지 못하게 한다
    private boolean denied(String header) {
        return token == null
                || header == null
                || !MessageDigest.isEqual(token, header.trim().getBytes(StandardCharsets.UTF_8));
    }

    /** 푸시 요청 본문. url은 사이트 안 경로만 허용한다(@Pattern, '//'·'/\'로 시작하는 다른 사이트 주소는 거부). */
    public record Broadcast(
            @NotBlank @Size(max = 40) String title,
            @NotBlank @Size(max = 120) String body,
            @NotBlank @Size(max = 200) @Pattern(regexp = "/(?![/\\\\])[A-Za-z0-9/_?=&%.\\-]*") String url,
            Long testUserSeq) {}

    /** 푸시 발송. testUserSeq가 있으면 그 회원의 브라우저에만(시험 발송), 없으면 모든 구독에 보낸다. */
    // @RequestHeader: X-Admin-Token 헤더 값을 받는다(없으면 null)
    @PostMapping("/push")
    public ResponseEntity<Map<String, Object>> push(
            @RequestHeader(value = "X-Admin-Token", required = false) String header,
            @Valid @RequestBody Broadcast request) {
        if (denied(header)) return ResponseEntity.notFound().build();
        if (!sender.enabled())
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "웹 푸시 키(VAPID)가 설정되지 않았습니다."));
        if (request.testUserSeq() == null) {
            Boolean allowed =
                    counter.tryIncrement("push-broadcast", LocalDate.now(ZoneId.of("Asia/Seoul")), DAILY_BROADCASTS);
            // null은 횟수를 셀 수 없는 상태(DB 오류 등)다. 하루 한도를 확인하지 못하면 전체 발송을 막는다.
            if (allowed == null)
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .body(Map.of("message", "오늘 전체 발송 횟수를 확인하지 못했습니다. 잠시 후 다시 시도해 주세요."));
            if (Boolean.FALSE.equals(allowed))
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .body(Map.of("message", "전체 발송은 하루 " + DAILY_BROADCASTS + "번까지입니다."));
        }
        List<PushSubscriptions.Row> rows = subscriptions.all(request.testUserSeq());
        String json = new PushMessage(
                        request.title().strip(),
                        request.body().strip(),
                        request.url(),
                        request.testUserSeq() == null ? "notice" : "notice-test",
                        List.of())
                .json(mapper);
        AtomicInteger sent = new AtomicInteger(), removed = new AtomicInteger(), failed = new AtomicInteger();
        for (var row : rows) {
            // GONE(410·404): 브라우저가 구독을 끊었으므로 DB에서도 지운다
            switch (sender.send(row.target(), json, "notice")) {
                case ACCEPTED -> sent.incrementAndGet();
                case GONE -> {
                    subscriptions.deleteHash(row.hash());
                    removed.incrementAndGet();
                }
                default -> failed.incrementAndGet();
            }
        }
        log.info(
                "관리자 푸시 발송: test={}, targets={}, sent={}, removed={}, failed={}",
                request.testUserSeq() != null,
                rows.size(),
                sent,
                removed,
                failed);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("targets", rows.size());
        result.put("sent", sent.get());
        result.put("removed", removed.get());
        result.put("failed", failed.get());
        return ResponseEntity.ok(result);
    }

    /** 가입 인증 메일 다시 보내기(인증 전 회원만). 메일 한도·재요청 간격 규칙은 회원이 직접 요청할 때와 같다. 발송량이 다 차면 429, 발송 실패는 503. */
    @PostMapping("/members/{userSeq}/resend-verification")
    public ResponseEntity<Map<String, Object>> resend(
            @RequestHeader(value = "X-Admin-Token", required = false) String header, @PathVariable long userSeq) {
        if (denied(header)) return ResponseEntity.notFound().build();
        var user = users.findById(userSeq).orElse(null);
        if (user == null || !"N".equals(user.getWithdrawalYn()))
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "회원을 찾을 수 없습니다."));
        if ("Y".equals(user.getEmailCertifyYn()))
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "이미 인증을 마친 회원입니다."));
        CertifyService.ResendResult result;
        try {
            // 회원이 직접 요청할 때(CertifyController)와 같은 MailGate를 거쳐 동시 발송 수를 제한한다. 하루 발송량은 EmailUtilImpl 안의 MailBudget이 센다
            result = mailGate.run(
                    () -> certify.resendAccountVerificationResult(new CertifyDTO.UserInfo(user.getUserEmail())));
        } catch (EmailDeliveryException | MailException failure) {
            // 회원 화면과 달리 관리자에게는 가입 여부를 숨길 필요가 없으므로 실패 이유를 그대로 알려 준다
            if (EmailDeliveryException.quotaReached(failure)) {
                log.warn("관리자 인증 메일 재발송: 오늘 메일 발송량을 모두 사용함 userSeq={}", userSeq);
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .body(Map.of("message", "최근 24시간 메일 발송 한도에 닿아 보내지 못했습니다. 몇 시간 뒤 다시 시도해 주세요."));
            }
            log.error("관리자 인증 메일 재발송 실패: userSeq={}", userSeq, failure);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "인증 메일을 보내지 못했습니다. 잠시 후 다시 시도해 주세요."));
        }
        // 회원 화면과 달리 관리자에게는 보내지 않은 이유를 알려 준다(가입 여부를 숨길 필요가 없다).
        return switch (result) {
            case SENT -> ResponseEntity.ok(Map.of("message", "인증 메일을 다시 보냈습니다(링크 24시간 유효)."));
            case TOO_SOON ->
                ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("message", "4분 안에 보낸 인증 메일이 있어 보내지 않았습니다. 잠시 후 다시 시도해 주세요."));
            case CAPPED ->
                ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("message", "이 회원에게 최근 24시간 동안 보낼 수 있는 인증 메일 수를 다 써서 보내지 않았습니다."));
            case LOCKED ->
                ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "잠긴 계정이라 인증 메일을 보내지 않았습니다."));
            case NOT_PENDING ->
                ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("message", "인증을 기다리는 계정이 아니라 인증 메일을 보내지 않았습니다."));
        };
    }

    /** 회원 요청을 받은 운영자의 탈퇴 처리. */
    @PostMapping("/members/{userSeq}/withdraw")
    public ResponseEntity<Map<String, Object>> withdraw(
            @RequestHeader(value = "X-Admin-Token", required = false) String header, @PathVariable long userSeq) {
        if (denied(header)) return ResponseEntity.notFound().build();
        var outcome = accounts.withdrawByOperator(userSeq);
        return outcome.ok()
                ? ResponseEntity.ok(Map.of("message", "탈퇴 처리했습니다."))
                : ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", outcome.message()));
    }
}
