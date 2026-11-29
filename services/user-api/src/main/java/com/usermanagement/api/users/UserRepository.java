package com.usermanagement.api.users;

import java.util.Optional;

public interface UserRepository {

    /** Creates the profile if it doesn't exist yet. @return false if it already existed (idempotent retry) */
    boolean insert(User user);

    Optional<User> findById(String id);

    /** @return false if no user with this id exists */
    boolean updateName(String id, String firstName, String lastName);

    /** Raises tutorialVersion if {@code version} is higher; lower/equal is a no-op. @return false if no such user */
    boolean raiseTutorialVersion(String id, int version);

}
