package uz.zyrak.admin;


import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import uz.zyrak.admin.subscription.SubscriptionPlan;

import java.util.Collection;
import java.util.List;

/**
 * Spring Security principal wrapping an {@link AdminUser}.
 * <p>
 * Exposes:
 * - username / password for Spring Security's auth flow
 * - role + ownerId so controllers can do access checks without a DB round-trip
 * - plan so limit checks don't require a DB round-trip
 * - locale so the frontend language is available immediately on login
 */
@Getter
public class AdminUserDetails implements UserDetails {

    private final Long id;
    private final String username;
    private final String password;
    private final AdminRole role;
    private final Long ownerId;
    private final Long telegramId;
    private final boolean active;
    private final SubscriptionPlan plan;
    private final String locale;

    public AdminUserDetails(AdminUser user, SubscriptionPlan plan) {
        this.id = user.getId();
        this.username = user.getUsername();
        this.password = user.getPasswordHash();
        this.role = user.getRole();
        this.ownerId = user.getOwnerId();
        this.telegramId = user.getTelegramId();
        this.active = user.isActive();
        this.plan = plan;
        this.locale = user.getLocale() != null ? user.getLocale() : "uz";
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return active;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return active;
    }

    public boolean isSuperAdmin() {
        return role == AdminRole.SUPER_ADMIN;
    }

    public boolean isOwner() {
        return role == AdminRole.OWNER;
    }

}