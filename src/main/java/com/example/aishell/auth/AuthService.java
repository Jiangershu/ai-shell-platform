package com.example.aishell.auth;

import com.example.aishell.account.UserAccount;
import com.example.aishell.account.UserAccountRepository;
import com.example.aishell.auth.dto.AuthResponse;
import com.example.aishell.auth.dto.LoginRequest;
import com.example.aishell.auth.dto.RegisterRequest;
import com.example.aishell.auth.dto.SendCodeRequest;
import com.example.aishell.auth.dto.SendCodeResponse;
import com.example.aishell.auth.dto.UserView;
import com.example.aishell.common.BusinessException;
import com.example.aishell.common.UnauthorizedException;
import com.example.aishell.config.AuthProperties;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{3,32}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PASSWORD_PATTERN = Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d).{8,64}$");
    private static final Set<String> TARGET_TYPES = Set.of("PHONE", "EMAIL");
    private static final Set<String> SCENES = Set.of("REGISTER", "LOGIN", "RESET");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final UserAccountRepository accountRepository;
    private final VerificationCodeRepository verificationCodeRepository;
    private final CodeSender codeSender;
    private final JwtService jwtService;
    private final AuthProperties authProperties;
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(UserRepository userRepository,
                       UserAccountRepository accountRepository,
                       VerificationCodeRepository verificationCodeRepository,
                       CodeSender codeSender,
                       JwtService jwtService,
                       AuthProperties authProperties) {
        this.userRepository = userRepository;
        this.accountRepository = accountRepository;
        this.verificationCodeRepository = verificationCodeRepository;
        this.codeSender = codeSender;
        this.jwtService = jwtService;
        this.authProperties = authProperties;
    }

    public SendCodeResponse sendCode(SendCodeRequest request) {
        String target = request.target().trim();
        String targetType = request.targetType().trim().toUpperCase(Locale.ROOT);
        String scene = request.scene().trim().toUpperCase(Locale.ROOT);
        if (!TARGET_TYPES.contains(targetType)) {
            throw new BusinessException("验证码接收类型仅支持 PHONE 或 EMAIL");
        }
        if (!SCENES.contains(scene)) {
            throw new BusinessException("验证码场景仅支持 REGISTER / LOGIN / RESET");
        }
        if ("PHONE".equals(targetType) && !PHONE_PATTERN.matcher(target).matches()) {
            throw new BusinessException("手机号格式不正确");
        }
        if ("EMAIL".equals(targetType) && !EMAIL_PATTERN.matcher(target).matches()) {
            throw new BusinessException("邮箱格式不正确");
        }
        if ("REGISTER".equals(scene)) {
            if ("PHONE".equals(targetType) && userRepository.existsByPhone(target)) {
                throw new BusinessException("该手机号已注册，请直接登录");
            }
            if ("EMAIL".equals(targetType) && userRepository.existsByEmail(target)) {
                throw new BusinessException("该邮箱已注册，请直接登录");
            }
        }
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        VerificationCode entity = new VerificationCode();
        entity.setTarget(target);
        entity.setTargetType(targetType);
        entity.setCode(code);
        entity.setScene(scene);
        entity.setUsed(0);
        entity.setExpiresAt(LocalDateTime.now().plusMinutes(authProperties.getCodeExpireMinutes()));
        verificationCodeRepository.save(entity);
        codeSender.send(target, targetType, code, scene);
        String message = "验证码已发送，有效期 " + authProperties.getCodeExpireMinutes() + " 分钟";
        return new SendCodeResponse(target, targetType, scene, message,
                authProperties.isExposeCode() ? code : null);
    }

    @Transactional
    public UserView register(RegisterRequest request) {
        String username = trimToNull(request.username());
        String email = trimToNull(request.email());
        String phone = trimToNull(request.phone());
        String code = trimToNull(request.code());
        if (username == null && email == null && phone == null) {
            throw new BusinessException("用户名、邮箱、手机号至少填写一项");
        }
        if (username != null && !USERNAME_PATTERN.matcher(username).matches()) {
            throw new BusinessException("用户名需为 3-32 位字母、数字或下划线");
        }
        if (email != null && !EMAIL_PATTERN.matcher(email).matches()) {
            throw new BusinessException("邮箱格式不正确");
        }
        if (phone != null && !PHONE_PATTERN.matcher(phone).matches()) {
            throw new BusinessException("手机号格式不正确");
        }
        String password = request.password() == null ? "" : request.password();
        if (!PASSWORD_PATTERN.matcher(password).matches()) {
            throw new BusinessException("密码需为 8-64 位，且同时包含字母和数字");
        }
        if (username != null && userRepository.existsByUsername(username)) {
            throw new BusinessException("用户名已被注册");
        }
        if (email != null && userRepository.existsByEmail(email)) {
            throw new BusinessException("邮箱已被注册");
        }
        if (phone != null && userRepository.existsByPhone(phone)) {
            throw new BusinessException("手机号已被注册");
        }
        // 手机号 / 邮箱注册必须先通过验证码校验
        if (phone != null) {
            requireCode(phone, "PHONE", "REGISTER", code);
        } else if (email != null) {
            requireCode(email, "EMAIL", "REGISTER", code);
        }
        if (username == null) {
            username = generateUsername();
        }
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setEmail(email);
        user.setPhone(phone);
        user.setStatus(1);
        userRepository.save(user);

        UserAccount account = new UserAccount();
        account.setUserId(user.getId());
        account.setBalance(new BigDecimal("0.0000"));
        account.setVersion(0);
        accountRepository.save(account);
        return toView(user, account.getBalance());
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        String account = request.account().trim();
        User user = userRepository.findFirstByUsernameOrEmailOrPhone(account, account, account)
                .orElseThrow(() -> new BusinessException("账号或密码错误"));
        if (!Integer.valueOf(1).equals(user.getStatus())) {
            throw new BusinessException("账号已被禁用，请联系管理员");
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BusinessException("账号或密码错误");
        }
        String token = jwtService.issue(user.getId());
        BigDecimal balance = accountRepository.findById(user.getId())
                .map(UserAccount::getBalance)
                .orElse(BigDecimal.ZERO);
        return new AuthResponse(token, "Bearer", jwtService.expireSeconds(), toView(user, balance));
    }

    @Transactional(readOnly = true)
    public UserView me(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("用户不存在或登录状态已失效"));
        BigDecimal balance = accountRepository.findById(userId)
                .map(UserAccount::getBalance)
                .orElse(BigDecimal.ZERO);
        return toView(user, balance);
    }

    private void requireCode(String target, String targetType, String scene, String code) {
        if (code == null) {
            throw new BusinessException("请先获取验证码");
        }
        VerificationCode record = verificationCodeRepository
                .findTopByTargetAndTargetTypeAndSceneAndUsedOrderByCreatedAtDesc(target, targetType, scene, 0)
                .orElseThrow(() -> new BusinessException("验证码不存在或已失效，请重新获取"));
        if (record.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BusinessException("验证码已过期，请重新获取");
        }
        if (!record.getCode().equals(code)) {
            throw new BusinessException("验证码不正确");
        }
        if (verificationCodeRepository.markUsed(record.getId()) != 1) {
            throw new BusinessException("验证码已使用，请重新获取");
        }
    }

    private String generateUsername() {
        for (int i = 0; i < 10; i++) {
            String candidate = "u_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
            if (!userRepository.existsByUsername(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("生成用户名失败，请重试");
    }

    private UserView toView(User user, BigDecimal balance) {
        return new UserView(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getPhone(),
                user.getStatus(),
                balance == null ? BigDecimal.ZERO : balance,
                user.getCreatedAt());
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
