package com.toady.web.app.certify.service;

import com.toady.web.app.certify.dto.CertifyDTO;
import com.toady.web.app.certify.entity.CertifyEntity;
import com.toady.web.app.certify.repository.CertifyRepository;
import com.toady.web.app.user.entity.UserEntity;
import com.toady.web.app.user.repository.UserRepository;
import com.toady.web.core.constants.ResultCode;
import com.toady.web.core.redis.SlidingWindows;
import com.toady.web.core.response.ResData;
import com.toady.web.core.util.StrUtils;
import com.toady.web.core.util.email.EmailDeliveryException;
import com.toady.web.core.util.email.EmailTemplates;
import com.toady.web.core.util.email.EmailUtilService;
import jakarta.annotation.PostConstruct;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * packageName    : com.toady.web.app.certify.service
 * fileName       : CertifyService
 * author         : youn
 * date           : 2022/06/11
 * description    : 인증 서비스
 * ===========================================================
 * DATE              AUTHOR             NOTE
 * -----------------------------------------------------------
 * 2022/06/11        youn       최초 생성
 *
 * 인증 코드 발급·확인을 맡는다. 두 종류가 있다.
 * - ACCOUNT: 가입 인증 링크(24시간 유효). 링크의 코드 + 가입 비밀번호가 맞으면 TB_USER.EMAIL_CERTIFY_YN을 Y로 바꾼다.
 * - FIND_PW: 비밀번호 재설정 코드(10분 유효, 4분 간격, 계정당 하루 5통).
 * 가입 인증 메일(가입·재가입·재발송)은 이메일당 24시간에 DAILY_ACCOUNT_MAILS통까지 보낸다(SlidingWindows에 기록).
 * 코드는 SHA-256 해시로만 TB_CERTIFY에 저장한다. 계정 행을 FOR UPDATE로 잠가 같은 계정의 동시 요청을 한 줄로 세운다.
 * 호출: CertifyController, UserService(가입 시 saveCertify·reissueAccountVerification).
 * 메일은 EmailUtilService로 보내고, 본문은 EmailTemplates로 만든다.
 */
// @Slf4j: log 필드 생성
@Slf4j
// @Service: 서비스 빈
@Service
public class CertifyService {

    // @Autowired: 필드 주입
    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CertifyRepository certifyRepository;

    @Autowired
    private EmailUtilService emailUtilService;

    // @Value: 메일 링크에 넣을 서비스 주소(TOADY_WEB_DOMAIN). 기본값이 없어 설정하지 않으면 앱이 뜨지 않는다
    @Value("${toady.web.domain}")
    private String DOMAIN;

    @Autowired
    private PasswordEncoder passwordEncoder;

    // 가입 인증 메일 발송 기록(이메일별 하루 상한). 요청 제한·로그인 실패와 같은 저장소(Redis, 없으면 메모리)를 쓴다
    @Autowired
    private SlidingWindows windows;

    /** 한 이메일로 하루(24시간)에 보내는 가입 인증 메일 수. 재발송·재가입을 반복해 메일 한도를 다 쓰거나 남의 메일함을 채우지 못하게 한다. */
    public static final int DAILY_ACCOUNT_MAILS = 5;

    static final java.time.Duration ACCOUNT_MAIL_WINDOW = java.time.Duration.ofDays(1);

    private static String accountMailKey(String email) {
        return "accountmail|" + email.trim().toLowerCase(Locale.ROOT);
    }
    /** 이 이메일로 오늘 보낼 수 있는 가입 인증 메일을 다 썼는지(최근 24시간 기준). */
    public boolean accountMailCapped(String email) {
        return windows.count(accountMailKey(email), ACCOUNT_MAIL_WINDOW) >= DAILY_ACCOUNT_MAILS;
    }
    /** 재가입 때 하루 상한에 걸리면 보여 주는 안내. */
    public static final String ACCOUNT_MAIL_CAPPED = "최근 24시간 동안 이 이메일로 보낼 수 있는 인증 메일(" + DAILY_ACCOUNT_MAILS
            + "통)을 모두 보냈어요. 이미 받은 메일의 링크를 열거나 몇 시간 뒤 다시 시도해 주세요.";

    /** 서비스 주소가 http(s) 절대 주소인지 시작할 때 확인한다. 잘못되면 앱 시작을 멈춘다. */
    // @PostConstruct: 의존성 주입이 끝난 직후 한 번 실행
    @PostConstruct
    void validateDomain() {
        try {
            var uri = URI.create(DOMAIN);
            if (uri.getHost() == null
                    || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getUserInfo() != null
                    || uri.getQuery() != null
                    || uri.getFragment() != null) {
                throw new IllegalArgumentException("Invalid service domain");
            }
        } catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "TOADY_WEB_DOMAIN must be an absolute HTTP(S) URL without credentials, query or fragment",
                    exception);
        }
    }

    /** DB에는 메일 본문(코드·링크 포함)을 남기지 않는다. 코드는 해시로만 저장한다. */
    static final String STORED_MESSAGE = "인증 메일 발송(본문은 보관하지 않음)";

    private static final String HASH_PREFIX = "h1:";
    /** 인증 코드를 SHA-256(base64url, 43자)으로 바꿔 저장한다. DB가 유출돼도 유효한 코드를 바로 쓸 수 없게 한다. */
    static String hashCode(String code) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
            return HASH_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
    /** 해시로 찾고, 배포 전에 발급된 평문 코드(최대 24시간 유효)도 받아 준다. */
    private CertifyEntity findCode(String type, String code, Long userSeq) {
        if (code == null || code.startsWith(HASH_PREFIX)) return null;
        // 메일에서 복사하며 섞인 공백·줄바꿈을 빼고, 비밀번호 찾기 코드(하이픈 없이 대문자로 발급)는 하이픈을 빼고 대문자로 맞춘 값도 찾아본다.
        String trimmed = code.replaceAll("\\s", "");
        String normalized = "FIND_PW".equals(type) ? trimmed.replace("-", "").toUpperCase(Locale.ROOT) : trimmed;
        for (String candidate : new LinkedHashSet<>(List.of(trimmed, normalized))) {
            // 저장된 해시값을 그대로 입력하는 경우는 정리한 값에서도 막는다.
            if (candidate.startsWith(HASH_PREFIX)
                    || candidate.toLowerCase(Locale.ROOT).startsWith(HASH_PREFIX)) return null;
            CertifyEntity hashed = certifyRepository.findByCertifyTypeAndCertifySendTypeAndCertifyCodeAndCreateUserSeq(
                    type, "EMAIL", hashCode(candidate), userSeq);
            if (hashed != null) return hashed;
            // 배포 전에 발급된 평문 코드(최대 24시간 유효)도 받아 준다.
            CertifyEntity plain = certifyRepository.findByCertifyTypeAndCertifySendTypeAndCertifyCodeAndCreateUserSeq(
                    type, "EMAIL", candidate, userSeq);
            if (plain != null) return plain;
        }
        return null;
    }

    /**
     * 가입 인증 코드를 저장하고 인증 메일을 발송합니다.
     * @Transactional이 없어 호출한 쪽(regUser 등)의 트랜잭션에 함께 묶인다. 메일이 실패하면 예외로 코드 저장까지 되돌린다.
     */
    public void saveCertify(CertifyDTO.Save param) {

        try {
            String certifyCode = StrUtils.createCode();

            // {email}·{code} 자리에 값을 넣고 URL 인코딩한다(+ 같은 문자가 깨지지 않게)
            String url = UriComponentsBuilder.fromUriString(DOMAIN)
                    .path("/certify")
                    .queryParam("userEmail", "{email}")
                    .queryParam("certifyCode", "{code}")
                    .encode()
                    .buildAndExpand(param.getUserEmail(), certifyCode)
                    .toUriString();
            String sendMessage = EmailTemplates.accountVerification(param.getUserNicName(), url, DOMAIN);

            CertifyEntity certifyParam = CertifyEntity.builder()
                    .certifyType(param.getCertifyType())
                    .certifySendType(param.getSendType())
                    .certifyCode(hashCode(certifyCode))
                    .certifyMessage(STORED_MESSAGE)
                    .certifyYn("N")
                    .createUserSeq(param.getUserSeq())
                    .createDt(LocalDateTime.now())
                    .build();

            certifyRepository.save(certifyParam);

            try {
                emailUtilService.sendSignupEmail(param.getUserEmail(), "[TOADY] 회원가입 이메일 인증", sendMessage);
            } catch (Exception e) {
                throw new EmailDeliveryException("회원가입 인증 이메일 발송에 실패했습니다.", e);
            }
            // 실제로 보낸 메일만 하루 상한에 센다(발송 실패는 세지 않아 바로 다시 요청할 수 있다)
            if ("ACCOUNT".equals(param.getCertifyType()))
                windows.add(accountMailKey(param.getUserEmail()), ACCOUNT_MAIL_WINDOW);

        } catch (Exception e) {
            if (e instanceof EmailDeliveryException emailDeliveryException) {
                throw emailDeliveryException;
            }
            log.error("회원가입 인증 정보 등록에 실패했습니다.", e);
            throw new IllegalStateException("회원가입 인증 정보를 등록하지 못했습니다.", e);
        }
    }

    /** 가입 인증 메일 재발송 결과. 회원 화면에는 드러내지 않고(가입 여부 보호) 관리자 화면에서만 이유를 보여 준다. */
    public enum ResendResult {
        /** 새 인증 메일을 보냈다. */
        SENT,
        /** 계정이 없거나 이미 인증했거나 탈퇴했다. */
        NOT_PENDING,
        /** 계정이 잠겨 있다. */
        LOCKED,
        /** 마지막 메일을 보낸 지 4분이 지나지 않았다. */
        TOO_SOON,
        /** 오늘 보낼 수 있는 인증 메일 수를 다 썼다. */
        CAPPED
    }

    /** 미인증 계정에 새 가입 링크를 발송한다. 이전 링크 폐기와 발급은 함께 롤백된다. */
    // @Transactional: 계정 잠금·이전 코드 폐기·새 코드 저장을 하나로 묶는다. 메일 실패 예외가 나면 전부 되돌린다
    @Transactional
    public ResponseEntity<ResData> resendAccountVerification(CertifyDTO.UserInfo param) {
        // 계정 유무·인증 여부·상태·간격·하루 상한과 상관없이 같은 응답을 돌려 이메일 존재 여부가 드러나지 않게 한다.
        // 상한 안내는 공통 문구에 들어 있어 계정 유무가 드러나지 않는다.
        resendAccountVerificationResult(param);
        return resendAccepted();
    }

    /** 재발송을 실제로 처리하고 결과를 돌려준다. 관리자 재발송(InternalAdminController)이 이유를 보여 줄 때 쓴다. */
    @Transactional
    public ResendResult resendAccountVerificationResult(CertifyDTO.UserInfo param) {
        // ASCII가 아닌 주소는 DB 비교 규칙상 다른 계정(예: é → e)에 맞을 수 있어 계정을 찾지 않는다(가입 규칙과 같다).
        if (!EmailRules.ascii(param.getUserEmail())) return ResendResult.NOT_PENDING;
        UserEntity user =
                userRepository.findByEmailForUpdate(param.getUserEmail().toLowerCase(Locale.ROOT));
        if (user == null || "Y".equals(user.getEmailCertifyYn()) || !"N".equals(user.getWithdrawalYn()))
            return ResendResult.NOT_PENDING;
        if (!"N".equals(user.getLockYn())) return ResendResult.LOCKED;
        var latest = certifyRepository.findTop1ByCertifyTypeAndCertifySendTypeAndCreateUserSeqOrderByCreateDtDesc(
                "ACCOUNT", "EMAIL", user.getUserSeq());
        if (latest != null && latest.getCreateDt().plusMinutes(4).isAfter(LocalDateTime.now()))
            return ResendResult.TOO_SOON;
        // 계정 행을 잠근 뒤라 동시 요청도 한 줄로 센다.
        if (accountMailCapped(user.getUserEmail())) return ResendResult.CAPPED;
        certifyRepository.invalidateAccountCodes(user.getUserSeq(), LocalDateTime.now());
        CertifyDTO.Save request =
                new CertifyDTO.Save(user.getUserSeq(), user.getUserEmail(), user.getUserNicName(), "ACCOUNT", "EMAIL");
        saveCertify(request);
        return ResendResult.SENT;
    }
    /** 재발송 요청에 항상 돌려주는 같은 응답(가입 여부를 숨긴다). */
    public static ResponseEntity<ResData> resendAccepted() {
        return ResponseEntity.ok(ResData.of(
                ResultCode.SUCCESS.getCode(),
                "인증을 기다리는 계정이면 새 인증 메일을 보냈습니다(링크 24시간 유효). 이미 인증했다면 바로 로그인해 주세요. 메일은 4분 간격, 하루 " + DAILY_ACCOUNT_MAILS
                        + "통까지 보낼 수 있어요."));
    }

    /** 가입 인증 코드를 확인하고 이메일 인증 상태를 갱신합니다. */
    @Transactional
    public ResponseEntity<ResData> certifyCheck(CertifyDTO.CheckParam param) {

        // ASCII가 아닌 주소는 '인증 요청 없음'과 같은 응답으로 바로 돌린다(악센트 변형 주소가 다른 계정에 맞지 않게).
        if (!EmailRules.ascii(param.getUserEmail())) {
            return ResponseEntity.ok()
                    .body(ResData.of(
                            ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getCode(),
                            ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getMessage()));
        }
        try {
            UserEntity userEntity =
                    userRepository.findByEmailForUpdate(param.getUserEmail().toLowerCase(Locale.ROOT));

            // 없는 이메일도 '인증 요청 없음'과 같은 응답을 준다(이 경로로 가입 여부를 대량 확인하지 못하게).
            CertifyEntity certifyEntity =
                    userEntity == null ? null : findCode("ACCOUNT", param.getCertifyCode(), userEntity.getUserSeq());

            if (certifyEntity == null) {
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getCode(),
                                ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getMessage()));
            }

            // 인증 링크를 가진 사람이 가입한 본인인지 비밀번호로 확인한다. 코드는 소비하지 않아 다시 시도할 수 있다.
            if (param.getUserPassword() == null
                    || !passwordEncoder.matches(param.getUserPassword(), userEntity.getUserPassword())) {
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.PASSWORD_MISMATCH_ERROR.getCode(),
                                "가입할 때 정한 비밀번호와 달라요. 기억나지 않으면 같은 이메일로 다시 가입해 주세요. 새 인증 메일을 보내 드려요."));
            }

            if ("Y".equals(certifyEntity.getCertifyYn())) {
                // 재발송·재가입으로 폐기된 예전 링크도 certifyYn='Y'다. 계정이 아직 미인증이면 '이미 인증됨'이 아니라 최신 메일을 쓰라고 안내한다.
                if (!"Y".equals(userEntity.getEmailCertifyYn())) {
                    return ResponseEntity.ok()
                            .body(ResData.of(
                                    ResultCode.EXPIRATION_TIME_EXCEEDED_ERROR.getCode(),
                                    "새 인증 메일이 발송되어 이 링크는 더 이상 쓸 수 없습니다. 가장 최근에 받은 인증 메일의 링크를 열어 주세요."));
                }
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.ALREADY_CERTIFY_ERROR.getCode(),
                                ResultCode.ALREADY_CERTIFY_ERROR.getMessage()));
            }
            // 가입 링크는 발급 후 24시간까지만 허용한다.
            if (!certifyEntity.getCreateDt().plusHours(24).isAfter(LocalDateTime.now())) {
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.EXPIRATION_TIME_EXCEEDED_ERROR.getCode(),
                                "가입 인증 링크의 유효시간 24시간이 지났습니다. 인증 메일을 다시 요청해 주세요."));
            }
            certifyEntity.setCertifyYn("Y");
            certifyEntity.setUpdateUserSeq(userEntity.getUserSeq());
            certifyEntity.setUpdateDt(LocalDateTime.now());

            // 트랜잭션 안에서 조회한 엔티티라 save 없이도 커밋 때 UPDATE되지만, 의도를 드러내려고 명시적으로 부른다
            certifyRepository.save(certifyEntity);

            userEntity.setEmailCertifyYn("Y");
            userEntity.setUpdateDt(LocalDateTime.now());
            userRepository.save(userEntity);

        } catch (Exception e) {
            // 예외를 전파해 회원 정보와 인증 코드 소비를 함께 롤백한다.
            throw new IllegalStateException("인증 처리에 실패했습니다.", e);
        }

        return ResponseEntity.ok()
                .body(ResData.of(ResultCode.CERTIFY_SUCCESS.getCode(), ResultCode.CERTIFY_SUCCESS.getMessage()));
    }

    /**
     * 미인증 계정을 다시 가입 정보로 덮어쓴 뒤 인증 메일을 새로 보낸다. 직전 메일이 4분 안이면 그 링크를 그대로 쓰게 하고 보내지 않는다.
     * 호출하는 쪽 트랜잭션 안에서 사용자 행이 잠겨 있어야 한다.
     */
    public boolean reissueAccountVerification(UserEntity user) {
        var latest = certifyRepository.findTop1ByCertifyTypeAndCertifySendTypeAndCreateUserSeqOrderByCreateDtDesc(
                "ACCOUNT", "EMAIL", user.getUserSeq());
        if (latest != null && latest.getCreateDt().plusMinutes(4).isAfter(LocalDateTime.now())) return false;
        // 하루 상한에 걸리면 보내지 않는다(regUser가 덮어쓰기 전에 먼저 확인해 안내한다)
        if (accountMailCapped(user.getUserEmail())) return false;
        certifyRepository.invalidateAccountCodes(user.getUserSeq(), LocalDateTime.now());
        saveCertify(
                new CertifyDTO.Save(user.getUserSeq(), user.getUserEmail(), user.getUserNicName(), "ACCOUNT", "EMAIL"));
        return true;
    }

    static final int DAILY_PASSWORD_MAILS = 5;

    /** 비밀번호 찾기 요청에 항상 돌려주는 같은 응답(가입 여부를 숨긴다). */
    public static ResponseEntity<ResData> passwordRequestAccepted() {
        return ResponseEntity.ok()
                .body(ResData.of(
                        ResultCode.SUCCESS.getCode(), "가입된 이메일이면 인증번호를 보냈습니다. 메일이 오지 않으면 스팸함을 확인하고 4분 뒤 다시 요청해 주세요."));
    }

    /** 비밀번호 재설정 코드를 발급합니다. 재요청은 4분 간격으로 제한합니다. */
    @Transactional
    public ResponseEntity<ResData> findPasswordRequestCertify(CertifyDTO.UserInfo param) {
        // ASCII가 아닌 주소(예: 켈빈 기호 K)는 소문자로 바꾸면 다른 계정 주소와 같아질 수 있어 계정을 찾지 않는다.
        if (!EmailRules.ascii(param.getUserEmail())) return passwordRequestAccepted();
        UserEntity userEntity =
                userRepository.findByEmailForUpdate(param.getUserEmail().toLowerCase(Locale.ROOT));

        // 가입 여부·계정 상태·재요청 간격과 상관없이 같은 응답을 돌려 이메일 존재 여부를 알아낼 수 없게 한다.
        // 탈퇴·잠금 계정에는 메일을 보내지 않는다.
        if (userEntity == null || !"N".equals(userEntity.getLockYn()) || !"N".equals(userEntity.getWithdrawalYn())) {
            return passwordRequestAccepted();
        }

        CertifyEntity certifyEntity =
                certifyRepository.findTop1ByCertifyTypeAndCertifySendTypeAndCreateUserSeqOrderByCreateDtDesc(
                        "FIND_PW", "EMAIL", userEntity.getUserSeq());

        if (certifyEntity != null) {
            LocalDateTime currentTime = LocalDateTime.now();
            long time = ChronoUnit.MINUTES.between(certifyEntity.getCreateDt(), currentTime);
            if ((int) time < 4) {
                return passwordRequestAccepted();
            }
        }
        // 한 계정에 하루 5통까지만 보낸다. 여러 계정·IP를 돌려 가며 요청해 하루 메일 한도(가입·알림 메일 포함)를 다 쓰지 못하게 한다.
        if (certifyRepository.countByCertifyTypeAndCreateUserSeqAndCreateDtGreaterThanEqual(
                        "FIND_PW",
                        userEntity.getUserSeq(),
                        LocalDateTime.now().toLocalDate().atStartOfDay())
                >= DAILY_PASSWORD_MAILS) {
            return passwordRequestAccepted();
        }

        try {
            // 사람이 직접 입력하므로 하이픈을 뺀 24자로 보낸다
            String certifyCode = StrUtils.createCode();
            certifyCode = certifyCode.replaceAll("-", "");

            String sendMessage = EmailTemplates.passwordReset(userEntity.getUserNicName(), certifyCode, DOMAIN);

            CertifyEntity certifyParam = CertifyEntity.builder()
                    .certifyType("FIND_PW")
                    .certifySendType("EMAIL")
                    .certifyCode(hashCode(certifyCode))
                    .certifyMessage(STORED_MESSAGE)
                    .certifyYn("N")
                    .createUserSeq(userEntity.getUserSeq())
                    .createDt(LocalDateTime.now())
                    .build();

            certifyRepository.save(certifyParam);

            try {
                // 요청에 적힌 문자열이 아니라 저장된 계정 주소로 보낸다(대소문자·유니코드 변형 주소로 다른 메일함에 코드가 가지 않게).
                emailUtilService.sendEmail(userEntity.getUserEmail(), "[TOADY] 비밀번호 재설정 인증번호", sendMessage);
            } catch (Exception exception) {
                // 발송 실패 시 새 코드와 요청 시각을 롤백해 즉시 재요청할 수 있게 한다.
                throw new EmailDeliveryException("비밀번호 재설정 이메일 발송에 실패했습니다.", exception);
            }

        } catch (Exception e) {
            if (e instanceof EmailDeliveryException delivery) throw delivery;
            throw new IllegalStateException("비밀번호 재설정 요청에 실패했습니다.", e);
        }

        // 실제로 보낸 경우도 없는 계정·재요청 간격과 같은 응답을 돌려 가입 여부가 드러나지 않게 한다.
        return passwordRequestAccepted();
    }

    /**
     * 10분 이내의 비밀번호 재설정 코드를 확인하고 새 비밀번호를 저장합니다.
     * 성공하면 쓴 코드와 같은 계정의 남은 재설정 코드를 모두 폐기한다. 비밀번호가 바뀌므로 기존 로그인 토큰도 무효가 된다.
     */
    @Transactional
    public ResponseEntity<ResData> certifyConfrimAndPasswordChange(CertifyDTO.PasswordChange param) {

        // ASCII가 아닌 주소는 '코드가 맞지 않음'과 같은 응답으로 바로 돌린다(악센트 변형 주소가 다른 계정에 맞지 않게).
        if (!EmailRules.ascii(param.getUserEmail())) {
            return ResponseEntity.ok()
                    .body(ResData.of(
                            ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getCode(),
                            ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getMessage()));
        }

        try {
            UserEntity userEntity =
                    userRepository.findByEmailForUpdate(param.getUserEmail().toLowerCase(Locale.ROOT));
            // 없는 계정·잠금·탈퇴 계정도 '코드가 맞지 않음'과 같은 응답으로 돌린다(잠기기 전에 받은 코드로 비밀번호를 바꾸지 못하게).
            if (userEntity == null
                    || !"N".equals(userEntity.getLockYn())
                    || !"N".equals(userEntity.getWithdrawalYn())) {
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getCode(),
                                ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getMessage()));
            }

            CertifyEntity certifyEntity = findCode("FIND_PW", param.getCertifyCode(), userEntity.getUserSeq());

            if (certifyEntity == null) {
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getCode(),
                                ResultCode.EMPTY_CERTIFY_REQUEST_ERROR.getMessage()));
            }

            // 이미 쓴 코드이거나, 다른 코드로 비밀번호를 바꿔 함께 폐기된 코드다(계정 인증과는 관계없다).
            if ("Y".equals(certifyEntity.getCertifyYn())) {
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.ALREADY_CERTIFY_ERROR.getCode(),
                                "이미 사용했거나 더 이상 쓸 수 없는 인증번호예요. 새 인증번호를 요청해 주세요."));
            }

            LocalDateTime currentTime = LocalDateTime.now();
            if (!certifyEntity.getCreateDt().plusMinutes(10).isAfter(currentTime)) {
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.EXPIRATION_TIME_EXCEEDED_ERROR.getCode(),
                                ResultCode.EXPIRATION_TIME_EXCEEDED_ERROR.getMessage()));
            }

            if (!param.getUserPassword().equals(param.getUserPasswordConfirm())) {
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.PASSWORD_MISMATCH_ERROR.getCode(),
                                ResultCode.PASSWORD_MISMATCH_ERROR.getMessage()));
            }

            Pattern passPattern = Pattern.compile("^(?=.*[A-Za-z])((?=.*\\d)|(?=.*\\W)).{6,}$");
            Matcher passMatcher = passPattern.matcher(param.getUserPassword());

            if (!passMatcher.find()) {
                return ResponseEntity.ok()
                        .body(ResData.of(
                                ResultCode.PASSWORD_PATTERN_VALID1_ERROR.getCode(),
                                ResultCode.PASSWORD_PATTERN_VALID1_ERROR.getMessage()));
            }

            userEntity.setUserPassword(passwordEncoder.encode(param.getUserPassword()));
            userEntity.setUpdateDt(LocalDateTime.now());
            userRepository.save(userEntity);

            certifyEntity.setCertifyYn("Y");
            certifyEntity.setUpdateUserSeq(userEntity.getUserSeq());
            certifyEntity.setUpdateDt(LocalDateTime.now());

            certifyRepository.save(certifyEntity);
            // 다른 코드로 동시에 변경을 시도해도 계정 잠금 뒤에는 폐기된 상태를 읽는다.
            certifyRepository.invalidatePasswordCodes(userEntity.getUserSeq(), LocalDateTime.now());

        } catch (Exception e) {
            // 예외를 전파해 회원 정보와 인증 코드 소비를 함께 롤백한다.
            throw new IllegalStateException("인증 처리에 실패했습니다.", e);
        }

        return ResponseEntity.ok().body(ResData.of(ResultCode.SUCCESS.getCode(), "비밀번호를 바꿨어요. 새 비밀번호로 로그인해 주세요."));
    }
}
