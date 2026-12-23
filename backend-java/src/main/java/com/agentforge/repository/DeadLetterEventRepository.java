package com.agentforge.repository;

import com.agentforge.entity.DeadLetterEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeadLetterEventRepository extends JpaRepository<DeadLetterEvent, UUID> {

    long countByTopic(String topic);
}
