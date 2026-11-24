package com.cosmos.cosmos_backend.dailyBattle.service;


import com.cosmos.cosmos_backend.common.exception.BusinessException;
import com.cosmos.cosmos_backend.dailyBattle.domain.ParticipationStatus;
import com.cosmos.cosmos_backend.dailyBattle.domain.entity.BattleParticipation;
import com.cosmos.cosmos_backend.dailyBattle.domain.entity.BattleSubmission;
import com.cosmos.cosmos_backend.dailyBattle.domain.GradingResult;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleParticipationRepository;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleSubmissionRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
@RequiredArgsConstructor
public class BattleResultSaveService {

    private final BattleParticipationRepository battleParticipationRepository;

    private final BattleSubmissionRepository battleSubmissionRepository;

    // 채점 결과 저장 메소드
    @Transactional
    public boolean saveGradedResult(
            Long participationId,
            UUID leaseToken,
            List<GradingResult> gradingResults
    ){

        // 해당 참여자 행에 대한 락 획득
        BattleParticipation battleParticipation = battleParticipationRepository.findByIdForUpdate(participationId).orElseThrow(
                () -> new BusinessException(HttpStatus.NOT_FOUND, "Participation_Not_Found")
        );

        // 임대 토큰, 참여 상태 검증
        if(!Objects.equals(battleParticipation.getLeaseToken(), leaseToken)
                || battleParticipation.getParticipationStatus() != ParticipationStatus.GRADING){
            return false;
        }

        Boolean allCorrect = true;

        // 채점 결과에 포함된 제출 id 목록 생성
        List<Long> submissionIds = gradingResults.stream()
                .map(GradingResult::submissionId)
                .toList();

        // 답안 3개를 한 번에 조회
        List<BattleSubmission> battleSubmissions = battleSubmissionRepository.findAllById(submissionIds);

        if (battleSubmissions.size() != submissionIds.size()) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "Battle_Submission_not_found");
        }

        Map<Long, BattleSubmission> submissionById = new HashMap<>();

        for (BattleSubmission battleSubmission : battleSubmissions) {
            submissionById.put(battleSubmission.getBattleSubmissionId(), battleSubmission);
        }

        // 개별 정답 기록
        for(GradingResult gradingResult : gradingResults){
            BattleSubmission battleSubmission = submissionById.get(gradingResult.submissionId());

            if (battleSubmission == null) {
                throw new BusinessException(HttpStatus.NOT_FOUND, "Battle_Submission_not_found");
            }

            if(gradingResult.correct()){
                battleSubmission.answerCorrect();
            }else {
                battleSubmission.answerIncorrect();
                allCorrect = false;
            }
        }

        // 전체 정답 여부 기록
        if(allCorrect){
            battleParticipation.isCorrect();
        } else {
            battleParticipation.isWrong();
        }

        battleParticipation.markEvaluatingComplete();

        return true;
    }
}
