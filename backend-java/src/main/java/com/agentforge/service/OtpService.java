package com.agentforge.service;

import com.agentforge.entity.EmailOtp;
import com.agentforge.entity.User;
import com.agentforge.exception.BadRequestException;
import com.agentforge.repository.EmailOtpRepository;
import com.agentforge.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OtpService {

    public static final String PURPOSE_SIGNUP = "SIGNUP";
    static final int OTP_LENGTH = 6;
    static final int MAX_ATTEMPTS = 5;
    static final Duration OTP_TTL = Duration.ofMinutes(10);
    static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);

    private final SecureRandom random = new SecureRandom();
    private final EmailOtpRepository otpRepository;
    private final UserRepository userRepository;
    private final EmailService emailService;

    public OtpService(
            EmailOtpRepository otpRepository,
            UserRepository userRepository,
            EmailService emailService
    ) {
        this.otpRepository = otpRepository;
        this.userRepository = userRepository;
        this.emailService = emailService;
    }

    @Transactional
    public OtpSendResult sendSignupOtp(String rawEmail) {
        String email = normalizeEmail(rawEmail);
        Instant now = Instant.now();

        Optional<EmailOtp> latest = otpRepository
                .findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(email, PURPOSE_SIGNUP);
        if (latest.isPresent()
                && latest.get().getCreatedAt() != null
                && Duration.between(latest.get().getCreatedAt(), now).compareTo(RESEND_COOLDOWN) < 0) {
            long waitSec = RESEND_COOLDOWN.minus(Duration.between(latest.get().getCreatedAt(), now)).toSeconds();
            throw new BadRequestException("Please wait " + Math.max(1, waitSec) + "s before requesting another code");
        }

        otpRepository.invalidateActiveForEmail(email, PURPOSE_SIGNUP, now);

        String code = generateNumericCode();
        Instant expiresAt = now.plus(OTP_TTL);
        otpRepository.save(new EmailOtp(email, sha256Hex(code), PURPOSE_SIGNUP, expiresAt));

        String channel = emailService.sendOtpEmail(email, code, OTP_TTL.toMinutes());
        return new OtpSendResult(email, true, false, expiresAt, channel);
    }

    @Transactional
    public boolean verifySignupOtp(String rawEmail, String rawCode) {
        String email = normalizeEmail(rawEmail);
        String code = rawCode == null ? "" : rawCode.trim();
        if (!code.matches("\\d{6}")) {
            throw new BadRequestException("OTP must be a 6-digit code");
        }

        EmailOtp otp = otpRepository
                .findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(email, PURPOSE_SIGNUP)
                .orElseThrow(() -> new BadRequestException("No verification code found. Request a new code."));

        if (otp.isConsumed()) {
            throw new BadRequestException("Verification code already used. Request a new code.");
        }
        if (otp.isExpired()) {
            throw new BadRequestException("Verification code expired. Request a new code.");
        }
        if (otp.getAttempts() >= MAX_ATTEMPTS) {
            throw new BadRequestException("Too many invalid attempts. Request a new code.");
        }

        byte[] expected = otp.getCodeHash().trim().getBytes(StandardCharsets.UTF_8);
        byte[] actual = sha256Hex(code).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            otp.setAttempts(otp.getAttempts() + 1);
            otpRepository.save(otp);
            int remaining = Math.max(0, MAX_ATTEMPTS - otp.getAttempts());
            throw new BadRequestException("Invalid verification code (" + remaining + " attempts left)");
        }

        otp.setConsumedAt(Instant.now());
        otpRepository.save(otp);

        Optional<User> userOpt = userRepository.findByEmailIgnoreCase(email);
        if (userOpt.isPresent()) {
            User user = userOpt.get();
            if (!user.isEmailVerified()) {
                user.setEmailVerified(true);
                userRepository.save(user);
            }
        }
        return true;
    }

    private String generateNumericCode() {
        int value = random.nextInt(1_000_000);
        return String.format("%0" + OTP_LENGTH + "d", value);
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new BadRequestException("Email is required");
        }
        return email.trim().toLowerCase();
    }

    public record OtpSendResult(
            String email,
            boolean sent,
            boolean verified,
            Instant expiresAt,
            String channel
    ) {
    }
}
