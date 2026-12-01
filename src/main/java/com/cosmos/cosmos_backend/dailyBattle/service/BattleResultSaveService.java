package com.cosmos.cosmos_backend.dailyBattle.service;


import com.cosmos.cosmos_backend.common.exception.BusinessException;
import com.cosmos.cosmos_backend.dailyBattle.domain.ParticipationStatus;
import com.cosmos.cosmos_backend.dailyBattle.domain.entity.BattleParticipation;
import com.cosmos.cosmos_backend.dailyBattle.domain.GradingResult;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleParticipationRepository;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleSubmissionRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.*;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class BattleResultSaveService {

    private final BattleParticipationRepository battleParticipationRepository;

    private final BattleSubmissionRepository battleSubmissionRepository;

    // 부하테스트를 위한 메트릭 (결과 저장 내부 구간 측정)
    @Value("${loadtest.metrics.enabled:false}")
    private boolean loadTestMetricsEnabled;

    // 채점 결과 저장 메소드
    @Transactional
    public boolean saveGradedResult(
            Long participationId,
            UUID leaseToken,
            List<GradingResult> gradingResults
    ){

        // 부하테스트를 위한 메트릭 (결과 저장 내부 구간 측정)
        long resultSaveStartedAtNanos = loadTestMetricsEnabled ? System.nanoTime() : 0L;

        // 해당 참여자 행에 대한 락 획득
        BattleParticipation battleParticipation = battleParticipationRepository.findByIdForUpdate(participationId).orElseThrow(
                () -> new BusinessException(HttpStatus.NOT_FOUND, "Participation_Not_Found")
        );

        // 부하테스트를 위한 메트릭 (결과 저장 내부 구간 측정)
        long participationLockCompletedAtNanos = loadTestMetricsEnabled ? System.nanoTime() : 0L;

        // 임대 토큰, 참여 상태 검증
        if(!Objects.equals(battleParticipation.getLeaseToken(), leaseToken)
                || battleParticipation.getParticipationStatus() != ParticipationStatus.GRADING){
            return false;
        }

        // 배틀 답안 3개가 모두 존재하는지 확인
        if (gradingResults.size() != 3) {
            throw new BusinessException(HttpStatus.INTERNAL_SERVER_ERROR, "Battle_Grading_Result_Count_Invalid");
        }

        GradingResult firstGradingResult = gradingResults.get(0);
        GradingResult secondGradingResult = gradingResults.get(1);
        GradingResult thirdGradingResult = gradingResults.get(2);

        boolean allCorrect = gradingResults.stream().allMatch(GradingResult::correct);

        // 부하테스트를 위한 메트릭 (결과 저장 내부 구간 측정)
        long submissionBulkUpdateStartedAtNanos = loadTestMetricsEnabled ? System.nanoTime() : 0L;

        // 답안 채점 결과 한 번에 저장
        int updatedSubmissionCount = battleSubmissionRepository.updateGradingResults(
                participationId,
                firstGradingResult.submissionId(),
                firstGradingResult.correct(),
                secondGradingResult.submissionId(),
                secondGradingResult.correct(),
                thirdGradingResult.submissionId(),
                thirdGradingResult.correct()
        );

        // 부하테스트를 위한 메트릭 (결과 저장 내부 구간 측정)
        long submissionBulkUpdateCompletedAtNanos = loadTestMetricsEnabled ? System.nanoTime() : 0L;

        // 저장된 답안 수와 채점 결과 수가 다르면 전체 저장 취소
        if (updatedSubmissionCount != gradingResults.size()) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "Battle_Submission_not_found");
        }

        // 전체 정답 여부 기록
        if(allCorrect){
            battleParticipation.isCorrect();
        } else {
            battleParticipation.isWrong();
        }

        battleParticipation.markEvaluatingComplete();

        // 부하테스트를 위한 메트릭 (결과 저장 내부 구간 측정)
        if (loadTestMetricsEnabled && TransactionSynchronizationManager.isSynchronizationActive()) {
            long entityUpdateCompletedAtNanos = System.nanoTime();

            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != TransactionSynchronization.STATUS_COMMITTED) {
                        return;
                    }

                    long transactionCompletedAtNanos = System.nanoTime();

                    log.info(
                            "LOADTEST_BATTLE_RESULT_SAVE_DETAIL participationId={} participationLockMicros={} submissionBulkUpdateMicros={} entityUpdateMicros={} flushCommitMicros={} totalMicros={}",
                            participationId,
                            TimeUnit.NANOSECONDS.toMicros(participationLockCompletedAtNanos - resultSaveStartedAtNanos),
                            TimeUnit.NANOSECONDS.toMicros(submissionBulkUpdateCompletedAtNanos - submissionBulkUpdateStartedAtNanos),
                            TimeUnit.NANOSECONDS.toMicros(entityUpdateCompletedAtNanos - submissionBulkUpdateCompletedAtNanos),
                            TimeUnit.NANOSECONDS.toMicros(transactionCompletedAtNanos - entityUpdateCompletedAtNanos),
                            TimeUnit.NANOSECONDS.toMicros(transactionCompletedAtNanos - resultSaveStartedAtNanos)
                    );
                }
            });
        }

        return true;
    }
}
