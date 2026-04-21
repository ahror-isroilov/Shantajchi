package uz.zyrak.admin.subscription;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.zyrak.admin.AdminUserDetails;
import uz.zyrak.admin.bots.RegisteredBotRepository;
import uz.zyrak.group.repository.GroupRepository;

@Service
@RequiredArgsConstructor
public class PlanEnforcer {

    private final GroupRepository groupRepository;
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

    public void requireDirectives(SubscriptionPlan plan) {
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

    public void requireKnowledgeBase(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) return;
        SubscriptionPlan plan = principal.getPlan();
        if (!plan.canUseKnowledgeBase()) {
            throw new PlanLimitException("KNOWLEDGE_BASE", plan, SubscriptionPlan.BUSINESS);
        }
    }

    public void requireCustomPrompt(AdminUserDetails principal) {
        if (principal.isSuperAdmin()) return;
        SubscriptionPlan plan = principal.getPlan();
        if (!plan.canUseCustomPrompt()) {
            throw new PlanLimitException("CUSTOM_PROMPT", plan, SubscriptionPlan.PRO);
        }
    }

    public void requireCustomPrompt(SubscriptionPlan plan) {
        if (!plan.canUseCustomPrompt()) {
            throw new PlanLimitException("CUSTOM_PROMPT", plan, SubscriptionPlan.PRO);
        }
    }
}