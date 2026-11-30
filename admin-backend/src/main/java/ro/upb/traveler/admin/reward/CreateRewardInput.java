package ro.upb.traveler.admin.reward;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Body of POST /admin/rewards: the reward fields and the stores that offer it. */
public record CreateRewardInput(
    @NotBlank @Size(max = 120) String title,
    @NotBlank @Size(max = 2000) String description,
    @NotNull @Min(1) @Max(1_000_000) Integer pointCost,
    @NotNull @Min(1) @Max(3650) Integer voucherValidDays,
    Instant availableFrom,
    Instant availableUntil,
    @Size(max = 100) List<@NotNull UUID> partnerIds) {

  RewardInput reward() {
    return new RewardInput(
        title, description, pointCost, voucherValidDays, availableFrom, availableUntil);
  }

  List<UUID> partners() {
    return partnerIds == null ? List.of() : partnerIds.stream().distinct().toList();
  }
}
