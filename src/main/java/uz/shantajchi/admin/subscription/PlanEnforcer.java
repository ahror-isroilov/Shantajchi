package uz.shantajchi.admin.subscription;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.shantajchi.admin.AdminUserDetails;
import uz.shantajchi.admin.bots.PersonaTemplate;
import uz.shantajchi.admin.bots.RegisteredBotRepository;
import uz.shantajchi.group.repository.GroupRepository;

@Service
@RequiredArgsConstructor
public class PlanEnforcer {

    private final GroupRepository       groupRepository;
    private final RegisteredBotRepository botRepository;

    @Transactional(readOnly = true)
    public void requireGroupSlot(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) return;
        SubscriptionPlan plan = principal.getPlan();
        long current = groupRepository.countByOwnerIdAndActiveTrue(principal.getOwnerId());
        if (current >= plan.maxGroups()) {
            throw new PlanLimitException("GROUP_LIMIT", plan, plan.nextPlan());
        }
    }

    @Transactional(readOnly = true)
    public void requireBotSlot(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) return;
        SubscriptionPlan plan = principal.getPlan();
        if (plan.maxBots() == 0) {
            throw new PlanLimitException("BOT_LIMIT", plan, SubscriptionPlan.BUSINESS);
        }
        long current = botRepository.countByOwnerIdAndActiveTrue(principal.getOwnerId());
        if (current >= plan.maxBots()) {
            throw new PlanLimitException("BOT_LIMIT", plan, plan.nextPlan());
        }
    }

    public void requireDirectives(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) return;
        SubscriptionPlan plan = principal.getPlan();
        if (!plan.canUseDirectives()) {
            throw new PlanLimitException("DIRECTIVES", plan, SubscriptionPlan.PRO);
        }
    }

    public void requirePersonaTypes(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) return;
        SubscriptionPlan plan = principal.getPlan();
        if (!plan.canUsePersonaTypes()) {
            throw new PlanLimitException("PERSONA_TYPES", plan, SubscriptionPlan.BUSINESS);
        }
    }

    public void requireCustomPersona(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) return;
        SubscriptionPlan plan = principal.getPlan();
        if (!plan.canUseCustomPersona()) {
            throw new PlanLimitException("CUSTOM_PERSONA", plan, SubscriptionPlan.ENTERPRISE);
        }
    }

    public void requireBotAnalytics(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) return;
        SubscriptionPlan plan = principal.getPlan();
        if (!plan.canUseBotAnalytics()) {
            throw new PlanLimitException("BOT_ANALYTICS", plan, SubscriptionPlan.BUSINESS);
        }
    }
}