package dev.dave.shakers.line;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.dave.shakers.users.User;

import java.util.UUID;

// Show username or guestName. userId is only there so the app can find you in the line, never for display.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MemberResponse(UUID userId, String username, String guestName) {

    public static MemberResponse from(QueuePartyMember member) {
        User user = member.getUser();
        return user != null
                ? new MemberResponse(user.getId(), user.getUsername(), null)
                : new MemberResponse(null, null, member.getGuestName());
    }
}
