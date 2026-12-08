package com.cosmos.cosmos_backend.dailyBattle.service;

import com.cosmos.cosmos_backend.common.Category;
import com.cosmos.cosmos_backend.dailyBattle.domain.entity.DailyBattle;
import com.cosmos.cosmos_backend.dailyBattle.repository.BattleCaseRepository;
import com.cosmos.cosmos_backend.dailyBattle.repository.DailyBattleRepository;
import com.cosmos.cosmos_backend.global.config.CacheConfig;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BattleProblemReadServiceTest {

    @Test
    void simultaneousReadsOfTheSameColdKeyShareOneDatabaseLoad() throws Exception {
        var battles = mock(DailyBattleRepository.class);
        var cases = mock(BattleCaseRepository.class);
        var firstLoad = new CountDownLatch(1);
        var releaseDatabase = new CountDownLatch(1);
        var secondThread = new AtomicReference<Thread>();

        when(battles.findById(16L)).thenAnswer(call -> {
            firstLoad.countDown();
            assertThat(releaseDatabase.await(5, TimeUnit.SECONDS)).isTrue();
            return Optional.of(new DailyBattle(LocalDate.of(2026, 12, 8), Category.ARRAY, "Title", "Body"));
        });
        when(cases.findByDailyBattle_BattleIdOrderByDisplayOrderAsc(16L)).thenReturn(List.of());

        try (var context = new AnnotationConfigApplicationContext();
             var requests = Executors.newFixedThreadPool(2)) {
            context.register(CacheConfig.class, BattleProblemCacheConfiguration.class,
                    BattleProblemLoader.class, BattleProblemReadService.class);
            context.registerBean(DailyBattleRepository.class, () -> battles);
            context.registerBean(BattleCaseRepository.class, () -> cases);
            context.refresh();

            var service = context.getBean(BattleProblemReadService.class);
            var first = requests.submit(() -> service.getBattleProblem(16L));
            try {
                assertThat(firstLoad.await(3, TimeUnit.SECONDS)).isTrue();
                var second = requests.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    return service.getBattleProblem(16L);
                });
                await().atMost(java.time.Duration.ofSeconds(3)).until(() -> {
                    var thread = secondThread.get();
                    if (thread == null) {
                        return false;
                    }
                    return thread.getState() == Thread.State.WAITING
                            || thread.getState() == Thread.State.TIMED_WAITING;
                });
                verify(battles, times(1)).findById(16L);
                releaseDatabase.countDown();
                assertThat(second.get(3, TimeUnit.SECONDS)).isEqualTo(first.get(3, TimeUnit.SECONDS));
                verify(cases, times(1)).findByDailyBattle_BattleIdOrderByDisplayOrderAsc(16L);
            } finally {
                releaseDatabase.countDown();
            }
        }
    }
}
