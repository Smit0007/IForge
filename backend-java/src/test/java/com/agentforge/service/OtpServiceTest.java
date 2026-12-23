package com.agentforge.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.agentforge.entity.EmailOtp;
import com.agentforge.entity.Role;
import com.agentforge.entity.User;
import com.agentforge.exception.BadRequestException;
import com.agentforge.repository.EmailOtpRepository;
import com.agentforge.repository.UserRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class OtpServiceTest {

    @Test
    void verifiesValidCodeAndMarksUserVerified() {
        EmailOtpRepository otpRepo = mock(EmailOtpRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        EmailService emailService = new EmailService(false, "");

        EmailOtp stored = new EmailOtp(
                "alice@example.com",
                OtpService.sha256Hex("123456"),
                OtpService.PURPOSE_SIGNUP,
                Instant.now().plusSeconds(300)
        );
        User user = new User("alice@example.com", "Alice", "hash", Role.USER);
        user.setEmailVerified(false);

        when(otpRepo.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(anyString(), anyString()))
                .thenReturn(Optional.of(stored));
        when(userRepo.findByEmailIgnoreCase("alice@example.com")).thenReturn(Optional.of(user));

        OtpService service = new OtpService(otpRepo, userRepo, emailService);
        assertTrue(service.verifySignupOtp("alice@example.com", "123456"));
        assertTrue(stored.isConsumed());
        assertTrue(user.isEmailVerified());
        verify(userRepo).save(user);
    }

    @Test
    void rejectsWrongCodeAndIncrementsAttempts() {
        EmailOtpRepository otpRepo = mock(EmailOtpRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        EmailService emailService = new EmailService(false, "");

        EmailOtp stored = new EmailOtp(
                "bob@example.com",
                OtpService.sha256Hex("654321"),
                OtpService.PURPOSE_SIGNUP,
                Instant.now().plusSeconds(300)
        );
        when(otpRepo.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(anyString(), anyString()))
                .thenReturn(Optional.of(stored));

        OtpService service = new OtpService(otpRepo, userRepo, emailService);
        assertThrows(BadRequestException.class, () -> service.verifySignupOtp("bob@example.com", "000000"));
        assertEquals(1, stored.getAttempts());
        verify(otpRepo).save(any(EmailOtp.class));
    }

    @Test
    void rejectsExpiredCode() {
        EmailOtpRepository otpRepo = mock(EmailOtpRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        EmailService emailService = new EmailService(false, "");

        EmailOtp expired = new EmailOtp(
                "carol@example.com",
                OtpService.sha256Hex("111111"),
                OtpService.PURPOSE_SIGNUP,
                Instant.now().minusSeconds(60)
        );
        when(otpRepo.findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(anyString(), anyString()))
                .thenReturn(Optional.of(expired));

        OtpService service = new OtpService(otpRepo, userRepo, emailService);
        assertThrows(BadRequestException.class, () -> service.verifySignupOtp("carol@example.com", "111111"));
    }
}
