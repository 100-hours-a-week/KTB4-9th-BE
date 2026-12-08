package com.cosmos.cosmos_backend.dailyBattle.service;

import com.cosmos.cosmos_backend.auth.domain.entity.User;
import com.cosmos.cosmos_backend.auth.repository.UserRepository;
import com.cosmos.cosmos_backend.common.Category;
import com.cosmos.cosmos_backend.dailyBattle.domain.ParticipationStatus;
import com.cosmos.cosmos_backend.dailyBattle.domain.entity.BattleParticipation;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleCaseRepository;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleParticipationRepository;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleSubmissionBulkRepository;
import com.cosmos.cosmos_backend.dailyBattle.repository.DailyBattleRepository;
import com.cosmos.cosmos_backend.dailyBattle.repository.OutboxEventRepository;
import com.cosmos.cosmos_backend.dailyBattle.scheduler.BattleSchedule;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DailyBattleParticipationTransactionTest {

    @Test
    void readsTheProblemOutsideTheTransactionAndReadsParticipationInsideIt() {
        try (var context = new AnnotationConfigApplicationContext()) {
            var users = registerMock(context, UserRepository.class);
            var participants = registerMock(context, BattleParticipationRepository.class);
            var problems = registerMock(context, BattleProblemReadService.class);
            registerMock(context, DailyBattleRepository.class);
            registerMock(context, BattleCaseRepository.class);
            registerMock(context, BattleSubmissionBulkRepository.class);
            registerMock(context, OutboxEventRepository.class);
            var clock = Clock.fixed(Instant.parse("2026-12-08T04:00:00Z"), ZoneId.of("Asia/Seoul"));
            context.registerBean(Clock.class, () -> clock);
            context.registerBean(BattleSchedule.class, () -> new BattleSchedule(
                    LocalTime.of(12, 50), LocalTime.of(13, 50), LocalTime.of(14, 0)));
            context.registerBean(PlatformTransactionManager.class, TestTransactionManager::new);
            context.register(TransactionConfiguration.class, DailyBattleService.class, BattleParticipationStore.class);
            context.refresh();

            var user = mock(User.class);
            when(users.existsById(7L)).thenReturn(true);
            when(problems.getBattleProblem(16L)).thenAnswer(call -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                        .as("battle problem cache read").isFalse();
                return new BattleProblemReadService.BattleProblem(
                        LocalDate.now(clock), Category.ARRAY, "Title", "Body", List.of());
            });
            when(participants.findByDailyBattleIdAndUser_Id(16L, 7L)).thenAnswer(call -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                        .as("participation lookup").isTrue();
                return Optional.of(new BattleParticipation(16L, user));
            });

            var result = context.getBean(DailyBattleService.class).battleParticipation(16L, 7L);

            assertThat(result.battleId()).isEqualTo(16L);
            assertThat(result.participationStatus()).isEqualTo(ParticipationStatus.IN_PROGRESS);
        }
    }

    private static <T> T registerMock(AnnotationConfigApplicationContext context, Class<T> type) {
        T bean = mock(type);
        context.registerBean(type, () -> bean);
        return bean;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionConfiguration {
    }

    private static class TestTransactionManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
