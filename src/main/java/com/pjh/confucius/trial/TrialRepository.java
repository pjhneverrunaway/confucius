package com.pjh.confucius.trial;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface TrialRepository extends JpaRepository<Trial, UUID> {

    Optional<Trial> findByInviteToken(String inviteToken);

    /**
     * Locks the Trial row for the duration of the transaction, serializing
     * trial-scoped mutations (member joins, SystemMessage.seq assignment)
     * per data-model.md's "enforced at the service layer ... inside the
     * same transaction as the insert" note.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Trial t where t.id = :id")
    Optional<Trial> lockById(UUID id);

    /**
     * FR-019: a memberId may have at most one ongoing (not yet judged)
     * trial at a time — checked before both create and join.
     */
    @Query("select count(m) from Trial t join TrialMember m on m.id.trialId = t.id "
            + "where m.id.memberId = :memberId and t.status <> :terminalStatus")
    long countOngoingForMember(UUID memberId, Trial.Status terminalStatus);
}
