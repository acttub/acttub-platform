package com.acttub.actingapi.coaching.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.web.ApiException;
import org.junit.jupiter.api.Test;

class ActorMemoryServiceTest {
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final ActorMemoryStore store = mock(ActorMemoryStore.class);

    @Test
    void valueIsTrimmedBeforeItIsStoredAsTheActors() {
        when(store.writeAsActor(USER, "goal", "무대에서 멈추지 않기"))
                .thenReturn(new ActorMemory("goal", "무대에서 멈추지 않기", true, null, Instant.EPOCH));

        ActorMemory written = new ActorMemoryService(store).write(USER, "goal", "  무대에서 멈추지 않기 ");

        assertThat(written.value()).isEqualTo("무대에서 멈추지 않기");
        verify(store).writeAsActor(USER, "goal", "무대에서 멈추지 않기");
        verifyNoMoreInteractions(store);
    }

    @Test
    void accountClosedAfterTheGateGets403AccountDeactivated() {
        assertThatThrownBy(() -> new ActorMemoryService(store).write(USER, "goal", "목표"))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.status()).isEqualTo(403);
                    assertThat(exception.getMessage()).isEqualTo("account_deactivated");
                });
        verify(store).writeAsActor(USER, "goal", "목표");
        verifyNoMoreInteractions(store);
    }

    @Test
    void blankValueIsRejectedWithoutWriting() {
        assertThatThrownBy(() -> new ActorMemoryService(store).write(USER, "goal", "  "))
                .isInstanceOf(BlankMemoryValue.class);
        verifyNoInteractions(store);
    }

    @Test
    void valueWithStackedCombiningMarksIsRejectedAndNotStored() {
        assertThatThrownBy(() -> new ActorMemoryService(store).write(USER, "goal", "Z\u0325\u031c\u0318\u0316\u0323x"))
                .isInstanceOf(ApiException.class).hasMessageContaining("unreadable_text");
        verifyNoInteractions(store);
    }
}
