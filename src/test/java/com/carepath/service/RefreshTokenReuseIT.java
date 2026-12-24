package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.carepath.domain.StaffType;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** AUTH-R19/R20 and review focus 2: rotation, replay detection, and the race between two refreshes. */
class RefreshTokenReuseIT extends IntegrationTest {

    @Autowired
    private RefreshTokenService refreshTokens;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate transactions;

    private Member member() {
        StaffFixtures staff = new StaffFixtures(jdbc);
        return staff.active(staff.verifiedClinic(), StaffType.NURSE);
    }

    @Test
    void aReplayedToken_isRefused_andTheRevocationOfTheWholeFamilySurvivesTheRefusal() {
        Member nurse = member();
        String first = refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 0);
        String second = refreshTokens.refresh(first).refreshToken();   // rotate: first is now used

        assertThatThrownBy(() -> refreshTokens.refresh(first)).isInstanceOf(InvalidRefreshTokenException.class);

        // The replay revoked every token of the user, including the live one, and stayed revoked.
        assertThat(openTokens(nurse.userId())).isZero();
        assertThatThrownBy(() -> refreshTokens.refresh(second)).isInstanceOf(InvalidRefreshTokenException.class);
    }

    @Test
    void concurrentRefresh_oneWins_familyRevoked() throws Exception {
        Member nurse = member();
        String token = refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 0);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<Boolean>> outcomes = new ArrayList<>();
        try {
            for (int i = 0; i < 2; i++) {
                outcomes.add(pool.submit(() -> {
                    start.await();
                    try {
                        refreshTokens.refresh(token);
                        return true;
                    } catch (InvalidRefreshTokenException refused) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int wins = 0;
            for (Future<Boolean> outcome : outcomes) {
                wins += outcome.get(30, TimeUnit.SECONDS) ? 1 : 0;
            }
            assertThat(wins).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(openTokens(nurse.userId())).as("the loser revoked the whole family").isZero();
    }

    @Test
    void anExpiredToken_isRefused_withoutRevokingTheFamily() {
        Member nurse = member();
        String live = refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 0);
        String expired = refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 0);
        jdbc.update("UPDATE refresh_token SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                com.carepath.security.Tokens.sha256Hex(expired));

        assertThatThrownBy(() -> refreshTokens.refresh(expired)).isInstanceOf(InvalidRefreshTokenException.class);
        assertThat(refreshTokens.refresh(live).refreshToken()).isNotBlank();
    }

    /** STP-7: only a token for the current password renews; an older one ends nothing else. */
    @Test
    void aRefreshTokenFromBeforeThePassword_isRefused_andEndsNothingElse() {
        Member nurse = member();
        String old = refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 0);
        jdbc.update("UPDATE app_user SET credential_version = 1 WHERE id = ?", nurse.userId());
        String current = refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 1);

        assertThatThrownBy(() -> refreshTokens.refresh(old)).isInstanceOf(InvalidRefreshTokenException.class);
        String next = refreshTokens.refresh(current).refreshToken();
        assertThat(refreshTokens.refresh(next).refreshToken()).isNotBlank();
    }

    /** STP-7: a renewal that read the old password writes its token after the change ended the others. */
    @Test
    void aRenewalThatStartedBeforeTheChange_givesNoLastingSession() {
        Member nurse = member();
        refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 0);
        jdbc.update("UPDATE app_user SET credential_version = 1 WHERE id = ?", nurse.userId());
        refreshTokens.endAll(nurse.userId(), "password set");
        assertThat(openTokens(nurse.userId())).isZero();

        String late = refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 0);
        assertThatThrownBy(() -> refreshTokens.refresh(late)).isInstanceOf(InvalidRefreshTokenException.class);
    }

    /** STP-7: another device renews while the change is being saved. It is refused, and the new session stays. */
    @Test
    void aRenewalDuringTheChange_cannotEndTheNewSession() throws Exception {
        Member nurse = member();
        String phone = refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 0);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            AtomicReference<Future<?>> renewal = new AtomicReference<>();
            String fresh = transactions.execute(change -> {
                jdbc.update("UPDATE app_user SET credential_version = 1 WHERE id = ?", nurse.userId());
                refreshTokens.endAll(nurse.userId(), "password changed");
                renewal.set(pool.submit(() -> refreshTokens.refresh(phone)));
                await().atMost(Duration.ofSeconds(20)).until(() -> waitingForARow() > 0);
                return refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 1);
            });

            assertThatThrownBy(() -> renewal.get().get(30, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(InvalidRefreshTokenException.class);
            assertThat(refreshTokens.refresh(fresh).refreshToken()).isNotBlank();
        } finally {
            pool.shutdownNow();
        }
    }

    /** Renewals held up by a row another transaction has changed. */
    private int waitingForARow() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                + "AND wait_event_type = 'Lock' AND query ILIKE '%refresh_token%'", Integer.class);
    }

    @Test
    void onlyTheHashIsStored() {
        Member nurse = member();
        String token = refreshTokens.issueForStaff(nurse.userId(), nurse.facilityId(), 0);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_token WHERE token_hash = ?", Integer.class, token))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_token WHERE token_hash = ?", Integer.class,
                com.carepath.security.Tokens.sha256Hex(token))).isEqualTo(1);
    }

    private int openTokens(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM refresh_token WHERE user_id = ? AND revoked_at IS NULL "
                + "AND used_at IS NULL", Integer.class, userId);
    }
}
