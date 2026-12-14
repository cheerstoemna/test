package com.reverde.auth.user;

import com.reverde.auth.AuthProperties;
import com.reverde.auth.dto.AuthDtos.AuthResponse;
import com.reverde.auth.dto.AuthDtos.CreateUserRequest;
import com.reverde.auth.dto.AuthDtos.LoginRequest;
import com.reverde.auth.dto.AuthDtos.RegisterRequest;
import com.reverde.auth.dto.AuthDtos.UserResponse;
import com.reverde.auth.token.TokenService;
import com.reverde.auth.token.TokenService.TokenUser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);
    private static final String WRONG_LOGIN = "Wrong email or password";

    private final AppUserRepository users;
    private final TokenService tokens;
    private final AuthProperties properties;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    /** Compared against when the email is unknown, so a wrong email takes as long as a wrong password. */
    private final String dummyHash = encoder.encode("not-a-real-password");

    public AccountService(AppUserRepository users, TokenService tokens, AuthProperties properties) {
        this.users = users;
        this.tokens = tokens;
        this.properties = properties;
    }

    /** Creates the first administrator when there is none, so somebody can create officer accounts. */
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.existsByRole(Role.ADMIN)) return;
        String email = normalize(properties.adminEmail());
        if (users.existsByEmail(email)) {
            log.warn("No ADMIN account exists and {} is already used by another account; no admin was created.", email);
            return;
        }
        users.save(new AppUser("Administrator", email, hash(properties.adminPassword()), Role.ADMIN));
        log.info("Created the first ADMIN account ({}). Change its password after the first login.", email);
    }

    /** Anyone can sign up, always as REPORTER: officers are created by an admin. */
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String email = normalize(request.email());
        if (users.existsByEmail(email)) throw new ResponseStatusException(HttpStatus.CONFLICT, "An account already uses this email");
        AppUser user = save(new AppUser(request.name().trim(), email, hash(request.password()), Role.REPORTER));
        return respond(user);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        AppUser user = users.findByEmail(normalize(request.email())).orElse(null);
        String password = request.password();
        boolean matches = fits(password) && encoder.matches(password, user == null ? dummyHash : user.getPasswordHash());
        if (user == null || !matches) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, WRONG_LOGIN);
        return respond(user);
    }

    @Transactional(readOnly = true)
    public UserResponse me(TokenUser caller) {
        return UserResponse.of(find(caller.id()));
    }

    @Transactional
    public void changePassword(TokenUser caller, String currentPassword, String newPassword) {
        AppUser user = find(caller.id());
        if (!fits(currentPassword) || !encoder.matches(currentPassword, user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The current password is wrong");
        }
        user.setPasswordHash(hash(newPassword));
    }

    @Transactional(readOnly = true)
    public List<UserResponse> list() {
        return users.findAllByOrderByIdAsc().stream().map(UserResponse::of).toList();
    }

    @Transactional
    public UserResponse create(CreateUserRequest request) {
        String email = normalize(request.email());
        if (users.existsByEmail(email)) throw new ResponseStatusException(HttpStatus.CONFLICT, "An account already uses this email");
        return UserResponse.of(save(new AppUser(request.name().trim(), email, hash(request.password()), request.role())));
    }

    @Transactional
    public UserResponse changeRole(Long id, Role role) {
        AppUser user = find(id);
        if (user.getRole() == Role.ADMIN && role != Role.ADMIN && users.countByRole(Role.ADMIN) == 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The last administrator cannot lose the ADMIN role");
        }
        user.setRole(role);
        return UserResponse.of(user);
    }

    private AuthResponse respond(AppUser user) {
        TokenService.Issued issued = tokens.issue(user);
        return new AuthResponse(issued.token(), issued.expiresAt(), UserResponse.of(user));
    }

    private AppUser save(AppUser user) {
        try {
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) { // two sign-ups with the same email at the same moment
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account already uses this email");
        }
    }

    private AppUser find(Long id) {
        return users.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
    }

    private String hash(String password) {
        if (!fits(password)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be 8 to 72 characters");
        return encoder.encode(password);
    }

    /** BCrypt only reads the first 72 bytes; longer passwords are refused instead of being cut silently. */
    private static boolean fits(String password) {
        return password != null && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
