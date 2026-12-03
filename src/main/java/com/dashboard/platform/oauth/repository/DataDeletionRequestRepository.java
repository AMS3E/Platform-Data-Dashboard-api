package com.dashboard.platform.oauth.repository;

import com.dashboard.platform.oauth.entity.DataDeletionRequest;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DataDeletionRequestRepository extends JpaRepository<DataDeletionRequest, UUID> {

    Optional<DataDeletionRequest> findByConfirmationCode(String confirmationCode);
}
