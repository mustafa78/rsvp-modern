package com.acme.rsvp.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class FinanceDtos {
  private FinanceDtos() {}

  public record DepartmentDto(String code, String name, boolean canPledge, boolean canCollect, boolean canManage) {}

  public record YearDto(Long id, String label, LocalDate startsOn, LocalDate endsOn,
      BigDecimal firstUnitRate, BigDecimal multiUnitRate, String status) {}

  public record SaveYearRequest(
      @NotBlank @Size(max = 30) String label,
      @NotNull LocalDate startsOn,
      @NotNull LocalDate endsOn,
      @NotNull @DecimalMin("0") BigDecimal firstUnitRate,
      @NotNull @DecimalMin("0") BigDecimal multiUnitRate) {}

  public record PledgeDto(BigDecimal units, BigDecimal calculatedAmount, BigDecimal amount,
      String overrideReason, String note, LocalDate pledgedOn, boolean imported) {}

  /** One head of family for a year. status is NOT_DONE or DONE until payments exist. */
  public record FamilyRow(Long personId, String itsNumber, String name, boolean active,
      PledgeDto lastYearTakhmeen, PledgeDto takhmeen, PledgeDto zabihat, String status) {}

  public record Totals(int families, int done, BigDecimal takhmeenTotal, BigDecimal zabihatTotal) {}

  public record FamiliesResponse(YearDto year, String previousYearLabel, Totals totals, List<FamilyRow> families) {}

  public record SavePledgeRequest(
      @DecimalMin("0") BigDecimal units,
      @NotNull @DecimalMin("0") BigDecimal amount,
      @Size(max = 255) String overrideReason,
      @Size(max = 500) String note) {}

  public record ImportRow(String itsNumber, BigDecimal units, BigDecimal amount, BigDecimal zabihatAmount, String note) {}

  public record ImportRequest(@NotNull List<ImportRow> rows) {}

  public record ImportResult(int takhmeenSaved, int zabihatSaved, int skippedHandEntered, List<String> unknownIts) {}

  public record AuditDto(Long id, String entity, Long entityId, String action, String before, String after,
      String actor, OffsetDateTime at) {}
}
