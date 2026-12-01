package com.cosmos.cosmos_backend.dailyBattle.repository;

import com.cosmos.cosmos_backend.dailyBattle.domain.entity.BattleSubmission;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface BattleSubmissionRepository extends JpaRepository<BattleSubmission,Long> {

    List<BattleSubmission> findByParticipation_participationId(Long participationId);

    // 답안 3개를 하나의 다중 행 INSERT 문으로 저장
    @Modifying
    @Query(value = """
            INSERT INTO battle_submissions
                (participation_id, battle_case_id, submitted_output, is_correct)
            VALUES
                (:participationId, :battleCaseId1, :submittedOutput1, NULL),
                (:participationId, :battleCaseId2, :submittedOutput2, NULL),
                (:participationId, :battleCaseId3, :submittedOutput3, NULL)
            """, nativeQuery = true)
    int insertAll(
            @Param("participationId") Long participationId,
            @Param("battleCaseId1") Long battleCaseId1,
            @Param("submittedOutput1") String submittedOutput1,
            @Param("battleCaseId2") Long battleCaseId2,
            @Param("submittedOutput2") String submittedOutput2,
            @Param("battleCaseId3") Long battleCaseId3,
            @Param("submittedOutput3") String submittedOutput3
    );

    // 답안 3개의 채점 결과를 하나의 UPDATE 문으로 저장
    @Modifying
    @Query(value = """
            UPDATE battle_submissions
            SET is_correct = CASE battle_submission_id
                WHEN :submissionId1 THEN :correct1
                WHEN :submissionId2 THEN :correct2
                WHEN :submissionId3 THEN :correct3
                ELSE is_correct
            END
            WHERE participation_id = :participationId
              AND battle_submission_id IN (
                  :submissionId1,
                  :submissionId2,
                  :submissionId3
              )
            """, nativeQuery = true)
    int updateGradingResults(
            @Param("participationId") Long participationId,
            @Param("submissionId1") Long submissionId1,
            @Param("correct1") boolean correct1,
            @Param("submissionId2") Long submissionId2,
            @Param("correct2") boolean correct2,
            @Param("submissionId3") Long submissionId3,
            @Param("correct3") boolean correct3
    );
}
