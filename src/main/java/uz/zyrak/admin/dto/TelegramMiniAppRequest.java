package uz.zyrak.admin.dto;

import jakarta.validation.constraints.NotBlank;

public record TelegramMiniAppRequest(
        @NotBlank String initData
) {}