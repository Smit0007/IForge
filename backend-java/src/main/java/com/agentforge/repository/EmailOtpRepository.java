package com.agentforge.repository;

import com.agentforge.entity.EmailOtp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailOtpRepository extends JpaRepository<EmailOtp, UUID> {

    Optional<EmailOtp> findTopByEmailIgnoreCaseAndPurposeOrderByCreatedAtDesc(String email, String purpose);

    @Modifying
    @Query("UPDATE EmailOtp o SET o.consumedAt = :now WHERE LOWER(o.email) = LOWER(:email) AND o.purpose = :purpose AND o.consumedAt IS NULL")
    int invalidateActiveForEmail(
            @Param("email") String email,
            @Param("purpose") String purpose,
            @Param("now") Instant now
    );
}
