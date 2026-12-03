package com.dashboard.platform.authentication;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.authentication.dto.request.RegisterRequest;
import com.dashboard.platform.authentication.dto.response.CurrentUserResponse;
import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.authentication.entity.UserStatus;
import com.dashboard.platform.authentication.mapper.UserMapper;
import com.dashboard.platform.authentication.mapper.UserMapperImpl;
import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Verifies the MapStruct-generated implementation (compiled from the {@link UserMapper} interface). */
class UserMapperTest {

    private final UserMapper mapper = new UserMapperImpl();

    @Test
    void registerRequestIsNormalisedAndServerFieldsAreLeftToTheService() {
        User user = mapper.toEntity(new RegisterRequest("  Ana@Example.COM ", " Ana ", "Correct-Horse-Battery-9"));
        assertThat(user.getEmail()).isEqualTo("ana@example.com");
        assertThat(user.getDisplayName()).isEqualTo("Ana");
        assertThat(user.getPasswordHash()).isNull();
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getRoles()).isEmpty();
        assertThat(user.getId()).isNotNull();
    }

    @Test
    void responsesNeverExposeThePasswordHash() {
        assertThat(Arrays.stream(CurrentUserResponse.class.getRecordComponents()).map(c -> c.getName()))
                .doesNotContain("passwordHash", "password");
        User user = User.builder().email("ana@example.com").displayName("Ana").passwordHash("{bcrypt}secret").build();
        CurrentUserResponse response = mapper.toCurrentUserResponse(user);
        assertThat(response.toString()).doesNotContain("{bcrypt}");
        assertThat(mapper.toUserSummaryResponse(user, Instant.now()).locked()).isFalse();
    }

    @Test
    void displayNamesKeepTheirCaseInEveryResponse() {
        User user = User.builder().email("ana@example.com").displayName("Ana María López").passwordHash("x").build();
        assertThat(mapper.toCurrentUserResponse(user).displayName()).isEqualTo("Ana María López");
        assertThat(mapper.toUserSummaryResponse(user, Instant.now()).displayName()).isEqualTo("Ana María López");
        assertThat(mapper.toAuthenticatedUser(user).displayName()).isEqualTo("Ana María López");
    }
}
