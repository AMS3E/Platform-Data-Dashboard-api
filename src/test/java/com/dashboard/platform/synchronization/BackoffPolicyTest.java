package com.dashboard.platform.synchronization;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.synchronization.support.BackoffPolicy;
import java.time.Duration;
import org.junit.jupiter.api.RepeatedTest;

class BackoffPolicyTest {

    @RepeatedTest(20)
    void delayGrowsExponentiallyWithJitterAndIsCapped() {
        Duration base = Duration.ofSeconds(30);
        Duration max = Duration.ofMinutes(30);
        assertThat(BackoffPolicy.delay(1, base, max)).isBetween(Duration.ofSeconds(15), Duration.ofSeconds(30));
        assertThat(BackoffPolicy.delay(3, base, max)).isBetween(Duration.ofSeconds(60), Duration.ofSeconds(120));
        assertThat(BackoffPolicy.delay(30, base, max)).isBetween(Duration.ofMinutes(15), Duration.ofMinutes(30));
    }
}
