package com.acttub.actingapi.feature.transfer.adapter;

import java.time.Clock;

import com.acttub.actingapi.feature.auth.app.GuestAccounts;
import com.acttub.actingapi.feature.auth.app.TransferredGuestActiveDays;
import com.acttub.actingapi.feature.profile.app.DiscoveryAnswerOwnership;
import com.acttub.actingapi.feature.profile.app.SignupAttributionOwnership;
import com.acttub.actingapi.feature.transfer.app.ExitSurveyOwnership;
import com.acttub.actingapi.feature.transfer.app.GuestTransferService;
import com.acttub.actingapi.feature.transfer.app.MemoryOwnership;
import com.acttub.actingapi.feature.transfer.app.NoteRatingOwnership;
import com.acttub.actingapi.feature.transfer.app.PracticeOwnership;
import com.acttub.actingapi.feature.transfer.app.PushRecords;
import com.acttub.actingapi.feature.transfer.app.ReadingOwnership;
import com.acttub.actingapi.feature.transfer.app.TransferCodeRepository;
import com.acttub.actingapi.feature.transfer.app.VideoOwnership;
import com.acttub.actingapi.platform.ledger.OperationOwnership;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 코드 해시의 키는 {@code JWT_SECRET} 에서 용도를 못박아 뽑는다({@code SignupTokens} 와 같은 방식).
 * 코드가 10분만 살아서 비밀을 바꾸면 그 사이 받아 둔 코드만 다시 받으면 된다.
 */
@Configuration
class GuestTransferConfiguration {

    @Bean
    GuestTransferService guestTransferService(
            TransferCodeRepository codes,
            GuestAccounts guests,
            PracticeOwnership practices,
            OperationOwnership operations,
            MemoryOwnership memories,
            ReadingOwnership readings,
            VideoOwnership videos,
            ExitSurveyOwnership surveys,
            NoteRatingOwnership ratings,
            SignupAttributionOwnership attributions,
            TransferredGuestActiveDays activeDays,
            PushRecords pushRecords,
            DiscoveryAnswerOwnership discoveryAnswers,
            Clock clock,
            @Value("${JWT_SECRET:}") String secret) {
        return new GuestTransferService(
                codes, guests, practices, operations, memories, readings, videos, surveys, ratings, attributions,
                activeDays, pushRecords, discoveryAnswers, clock, secret);
    }
}
