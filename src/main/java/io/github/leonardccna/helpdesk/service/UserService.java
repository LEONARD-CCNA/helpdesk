package io.github.leonardccna.helpdesk.service;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;
import io.github.leonardccna.helpdesk.repo.UserRepo;
import io.github.leonardccna.helpdesk.security.LoginThrottle;
import io.github.leonardccna.helpdesk.security.Passwords;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Logging in, passwords and managing accounts. */
public final class UserService {
    private static final Logger LOG = Logger.getLogger(UserService.class.getName());
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]{2,}$");

    private final Db db;
    private final Passwords passwords;
    private final LoginThrottle throttle;
    private final Clock clock;

    public UserService(Db db, Passwords passwords, LoginThrottle throttle, Clock clock) {
        this.db = db;
        this.passwords = passwords;
        this.throttle = throttle;
        this.clock = clock;
    }

    /** The outcome of a login attempt: a user, or a message to show. */
    public record Login(User user, String error) {
        public boolean ok() {
            return user != null;
        }
    }

    public Login login(String email, String password, String address) {
        String account = UserRepo.normalise(email);
        Duration wait = throttle.waitFor(account, address);
        if (!wait.isZero()) {
            long minutes = Math.max(1, (wait.toSeconds() + 59) / 60);
            return new Login(null, "Too many wrong passwords. Try again in " + minutes
                    + (minutes == 1 ? " minute." : " minutes."));
        }
        User u = db.read(c -> UserRepo.findByEmail(c, account));
        boolean ok;
        if (u == null) {
            passwords.burn(password);
            ok = false;
        } else {
            ok = passwords.matches(password == null ? "" : password, u.passwordHash());
        }
        if (!ok || !u.active()) {
            throttle.failed(account, address);
            LOG.info("Failed login for " + account + " from " + address);
            // The same message whatever went wrong, so it doesn't reveal which emails have accounts.
            return new Login(null, "That email and password don't match an active account.");
        }
        throttle.succeeded(account);
        if (passwords.needsRehash(u.passwordHash())) {
            String fresh = passwords.hash(password);
            db.tx(c -> {
                UserRepo.setPassword(c, u.id(), fresh, u.mustChangePassword());
                return null;
            });
        }
        return new Login(u, null);
    }

    public User find(long id) {
        return db.read(c -> UserRepo.find(c, id));
    }

    public List<User> all(User actor) {
        requireAdmin(actor);
        return db.read(UserRepo::all);
    }

    /** Active accounts, so IT can raise a ticket for someone who phoned. Staff only. */
    public List<User> people(User actor) {
        if (actor == null || !actor.role().isStaff()) {
            throw new Problem.Forbidden("Only IT can raise tickets for someone else.");
        }
        return db.read(UserRepo::all).stream().filter(User::active).toList();
    }

    public void changePassword(User user, String current, String fresh, String repeat) {
        User u = db.read(c -> UserRepo.find(c, user.id()));
        if (!passwords.matches(current == null ? "" : current, u.passwordHash())) {
            throw new Problem.Invalid("Your current password isn't right.");
        }
        if (fresh == null || !fresh.equals(repeat)) {
            throw new Problem.Invalid("The new passwords don't match.");
        }
        if (fresh.equals(current)) {
            throw new Problem.Invalid("Choose a password you haven't been using.");
        }
        String problem = Passwords.problem(fresh, u.email());
        if (problem != null) {
            throw new Problem.Invalid(problem);
        }
        String hash = passwords.hash(fresh);
        db.tx(c -> {
            UserRepo.setPassword(c, u.id(), hash, false);
            return null;
        });
    }

    /** Creates an account and returns its temporary password, which is shown to the admin once. */
    public String create(User actor, String email, String name, Role role, String department) {
        requireAdmin(actor);
        String e = UserRepo.normalise(email);
        if (!EMAIL.matcher(e).matches() || e.length() > 190) {
            throw new Problem.Invalid("Enter a full email address, like jane@example.co.ke.");
        }
        String n = name == null ? "" : name.strip();
        if (n.isEmpty() || n.length() > 120) {
            throw new Problem.Invalid("Enter the person's name (up to 120 characters).");
        }
        String d = department == null || department.isBlank() ? null : department.strip();
        if (d != null && d.length() > 80) {
            throw new Problem.Invalid("Keep the department under 80 characters.");
        }
        if (role == null) {
            throw new Problem.Invalid("Choose what the person can do.");
        }
        String temp = passwords.temporary();
        String hash = passwords.hash(temp);
        db.tx(c -> {
            if (UserRepo.findByEmail(c, e) != null) {
                throw new Problem.Invalid(e + " already has an account.");
            }
            return UserRepo.insert(c, e, n, role, d, hash, true, clock.instant());
        });
        LOG.info(actor.email() + " created an account for " + e + " as " + role);
        return temp;
    }

    public String resetPassword(User actor, long userId) {
        requireAdmin(actor);
        User u = existing(userId);
        String temp = passwords.temporary();
        String hash = passwords.hash(temp);
        db.tx(c -> {
            UserRepo.setPassword(c, u.id(), hash, true);
            return null;
        });
        LOG.info(actor.email() + " reset the password for " + u.email());
        return temp;
    }

    public void setActive(User actor, long userId, boolean active) {
        requireAdmin(actor);
        if (actor.id() == userId && !active) {
            throw new Problem.Invalid("You can't deactivate your own account.");
        }
        db.tx(c -> {
            User u = UserRepo.find(c, userId);
            if (u == null) {
                throw new Problem.NotFound("There's no such account.");
            }
            if (!active && u.role() == Role.ADMIN && UserRepo.countActiveAdmins(c) <= 1) {
                throw new Problem.Invalid("That's the last active admin; make someone else an admin first.");
            }
            UserRepo.setActive(c, userId, active);
            return null;
        });
    }

    public void setRole(User actor, long userId, Role role) {
        requireAdmin(actor);
        if (actor.id() == userId) {
            throw new Problem.Invalid("Ask another admin to change your own role.");
        }
        db.tx(c -> {
            User u = UserRepo.find(c, userId);
            if (u == null) {
                throw new Problem.NotFound("There's no such account.");
            }
            if (u.role() == Role.ADMIN && role != Role.ADMIN && u.active() && UserRepo.countActiveAdmins(c) <= 1) {
                throw new Problem.Invalid("That's the last active admin; make someone else an admin first.");
            }
            UserRepo.setRole(c, userId, role);
            return null;
        });
    }

    /**
     * On first start, creates the admin account so someone can log in. If no password was configured, a
     * temporary one is generated and written to the log once; it must be changed at first login.
     */
    public void bootstrapAdmin(String email, String password) {
        boolean empty = db.read(c -> UserRepo.count(c) == 0);
        if (!empty) {
            return;
        }
        boolean generated = password == null || password.isBlank();
        String pw = generated ? passwords.temporary() : password;
        if (!generated && Passwords.problem(pw, email) != null) {
            throw new IllegalStateException("HELPDESK_ADMIN_PASSWORD isn't acceptable: " + Passwords.problem(pw, email));
        }
        String hash = passwords.hash(pw);
        db.tx(c -> UserRepo.insert(c, email, "Administrator", Role.ADMIN, "IT", hash, generated, clock.instant()));
        if (generated) {
            LOG.warning("Created the first admin account " + email + " with temporary password " + pw
                    + " (it must be changed at first login)");
        } else {
            LOG.info("Created the first admin account " + email);
        }
    }

    private User existing(long id) {
        User u = db.read(c -> UserRepo.find(c, id));
        if (u == null) {
            throw new Problem.NotFound("There's no such account.");
        }
        return u;
    }

    private static void requireAdmin(User actor) {
        if (actor == null || actor.role() != Role.ADMIN) {
            throw new Problem.Forbidden("Only admins can manage accounts.");
        }
    }
}
