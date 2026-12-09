package com.certainlyinstock.user_service.Service;

import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.certainlyinstock.user_service.Entity.User;
import com.certainlyinstock.user_service.ExceptionHandlers.EmailAlreadyExistsException;
import com.certainlyinstock.user_service.ExceptionHandlers.UserNotFoundException;
import com.certainlyinstock.user_service.Repository.UserRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class UserServiceImpl implements UserService {

    private final UserRepository userRepository;

    /** See {@link #relink}. Off unless configured (the dev profile turns it on). */
    @Value("${users.relink-by-email:false}")
    private boolean relinkByEmail;

    @Override
    public User createUser(User user) {
        if (userRepository.existsByEmail(user.getEmail())) {
            throw new EmailAlreadyExistsException(user.getEmail());
        }
        user.setId(null);
        return userRepository.save(user);
    }

    @Override
    @Transactional(readOnly = true)
    public User getUserById(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new UserNotFoundException(id));
    }

    @Override
    @Transactional(readOnly = true)
    public User getUserByKeycloakId(String keycloakId) {
        return userRepository.findByKeycloakId(keycloakId)
                .orElseThrow(() -> new UserNotFoundException(
                        "No user profile found for the authenticated account"));
    }

    /**
     * Runs without a surrounding transaction so each repository call commits on its own. That
     * lets a lost insert race (two first requests from the same new user at once, which the
     * storefront does on login) be caught here and answered with the winner's row.
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public User getOrCreateCurrentUser(AuthenticatedAccount account) {
        Optional<User> existing = userRepository.findByKeycloakId(account.keycloakId());
        if (existing.isPresent()) {
            return existing.get();
        }

        String email = account.email();
        if (email == null || email.isBlank()) {
            throw new UserNotFoundException(
                    "No user profile found for the authenticated account, and the token has no"
                            + " email to create one from");
        }

        Optional<User> sameEmail = userRepository.findByEmail(email);
        if (sameEmail.isPresent()) {
            return relink(sameEmail.get(), account);
        }

        User user = new User();
        user.setKeycloakId(account.keycloakId());
        user.setEmail(email);
        user.setFirstName(orEmpty(account.firstName()));
        user.setLastName(orEmpty(account.lastName()));
        user.setRole(account.role());

        try {
            User created = userRepository.save(user);
            log.info("Created user profile {} for Keycloak account {} on first use",
                    created.getId(), account.keycloakId());
            return created;
        } catch (DataIntegrityViolationException ex) {
            // A concurrent request created it first.
            return userRepository.findByKeycloakId(account.keycloakId()).orElseThrow(() -> ex);
        }
    }

    /**
     * A profile already has this email but a different (or no) Keycloak id. That happens when
     * Keycloak loses its users but user_db keeps its rows, e.g. after {@code docker compose down}
     * (Keycloak runs in dev mode without a volume, so the realm is re-imported with new ids).
     * Moving the profile to the new id is only allowed where {@code relinkByEmail} is on
     * (the dev profile): in production a second account claiming the same email is a conflict.
     */
    private User relink(User profile, AuthenticatedAccount account) {
        if (!relinkByEmail) {
            throw new EmailAlreadyExistsException(profile.getEmail());
        }
        log.info("Linking user profile {} ({}) to Keycloak account {} (was {})",
                profile.getId(), profile.getEmail(), account.keycloakId(), profile.getKeycloakId());
        profile.setKeycloakId(account.keycloakId());
        return userRepository.save(profile);
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    @Override
    @Transactional(readOnly = true)
    public List<User> getAllUsers() {
        return userRepository.findAll();
    }

    @Override
    public User updateUser(Long id, User user) {
        User existing = getUserById(id);

        if (!existing.getEmail().equals(user.getEmail())
                && userRepository.existsByEmail(user.getEmail())) {
            throw new EmailAlreadyExistsException(user.getEmail());
        }

        existing.setEmail(user.getEmail());
        existing.setFirstName(user.getFirstName());
        existing.setLastName(user.getLastName());
        existing.setRole(user.getRole());
        return userRepository.save(existing);
    }

    @Override
    public void deleteUser(Long id) {
        if (!userRepository.existsById(id)) {
            throw new UserNotFoundException(id);
        }
        userRepository.deleteById(id);
    }
}
