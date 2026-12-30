package com.acme.rsvp.finance;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.acme.rsvp.finance.FinanceDtos.AuditDto;
import com.acme.rsvp.finance.FinanceDtos.DepartmentDto;
import com.acme.rsvp.finance.FinanceDtos.FamiliesResponse;
import com.acme.rsvp.finance.FinanceDtos.ImportRequest;
import com.acme.rsvp.finance.FinanceDtos.ImportResult;
import com.acme.rsvp.finance.FinanceDtos.PledgeDto;
import com.acme.rsvp.finance.FinanceDtos.SavePledgeRequest;
import com.acme.rsvp.finance.FinanceDtos.SaveYearRequest;
import com.acme.rsvp.finance.FinanceDtos.YearDto;
import com.acme.rsvp.model.Person;

import jakarta.validation.Valid;

/**
 * Finance API. Reachable only by finance roles and Super Admins (see WebSecurityConfig); the
 * service then checks the department and what the caller may do in it.
 */
@RestController
@RequestMapping("/api/finance")
public class FinanceController {

  private final FinanceService finance;

  public FinanceController(FinanceService finance) {
    this.finance = finance;
  }

  @GetMapping("/departments")
  public List<DepartmentDto> departments(@AuthenticationPrincipal Person actor) {
    return finance.departments(actor);
  }

  @PutMapping("/{dept}/records-email")
  public DepartmentDto recordsEmail(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @Valid @RequestBody FinanceDtos.RecordsEmailRequest req) {
    return finance.setRecordsEmail(actor, dept, req.email());
  }

  @GetMapping("/{dept}/years")
  public List<YearDto> years(@AuthenticationPrincipal Person actor, @PathVariable String dept) {
    return finance.years(actor, dept);
  }

  @PostMapping("/{dept}/years")
  public YearDto createYear(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @Valid @RequestBody SaveYearRequest req) {
    return finance.createYear(actor, dept, req);
  }

  @PutMapping("/{dept}/years/{yearId}")
  public YearDto updateYear(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId, @Valid @RequestBody SaveYearRequest req) {
    return finance.updateYear(actor, dept, yearId, req);
  }

  @PostMapping("/{dept}/years/{yearId}/open")
  public YearDto openYear(@AuthenticationPrincipal Person actor, @PathVariable String dept, @PathVariable Long yearId) {
    return finance.setYearStatus(actor, dept, yearId, FinanceYear.Status.OPEN);
  }

  @PostMapping("/{dept}/years/{yearId}/close")
  public YearDto closeYear(@AuthenticationPrincipal Person actor, @PathVariable String dept, @PathVariable Long yearId) {
    return finance.setYearStatus(actor, dept, yearId, FinanceYear.Status.CLOSED);
  }

  @GetMapping("/{dept}/years/{yearId}/families")
  public FamiliesResponse families(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId) {
    return finance.families(actor, dept, yearId);
  }

  @PutMapping("/{dept}/years/{yearId}/families/{personId}/pledges/{kind}")
  public PledgeDto savePledge(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId, @PathVariable Long personId, @PathVariable String kind,
      @Valid @RequestBody SavePledgeRequest req) {
    return finance.savePledge(actor, dept, yearId, personId, kind(kind), req);
  }

  @DeleteMapping("/{dept}/years/{yearId}/families/{personId}/pledges/{kind}")
  public void deletePledge(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId, @PathVariable Long personId, @PathVariable String kind) {
    finance.deletePledge(actor, dept, yearId, personId, kind(kind));
  }

  @PostMapping("/{dept}/years/{yearId}/import")
  public ImportResult importPledges(@AuthenticationPrincipal Person actor, @PathVariable String dept,
      @PathVariable Long yearId, @Valid @RequestBody ImportRequest req) {
    return finance.importPledges(actor, dept, yearId, req);
  }

  @GetMapping("/{dept}/audit")
  public List<AuditDto> audit(@AuthenticationPrincipal Person actor, @PathVariable String dept) {
    return finance.audit(actor, dept);
  }

  private static FinancePledge.Kind kind(String raw) {
    try {
      return FinancePledge.Kind.valueOf(raw.toUpperCase());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Unknown kind: " + raw);
    }
  }
}
