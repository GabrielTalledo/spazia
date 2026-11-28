package pe.edu.pucp.tesis.spazia.operations.internal.costs;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/** Costos del mes para el administrador (FE-93, RNF-11); 403 para cualquier otro rol. */
@RestController
class CostController {

    private final CostService service;
    private final ProblemFactory problems;
    private final Clock clock;

    CostController(CostService service, ProblemFactory problems, Clock clock) {
        this.service = service;
        this.problems = problems;
        this.clock = clock;
    }

    @GetMapping("/api/v1/costs")
    ResponseEntity<?> costs(@RequestParam(name = "month", required = false) String month, Authentication auth, HttpServletRequest request) {
        if (auth == null || auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_admin"))) {
            return problems.response(request, 403, null);
        }
        YearMonth m;
        try {
            m = month == null ? YearMonth.from(LocalDate.now(clock.withZone(CostService.LIMA))) : YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            return problems.response(request, 400, List.of(new FieldIssue("month", "Usa el formato AAAA-MM.")));
        }
        return ResponseEntity.ok(service.summary(m));
    }
}
