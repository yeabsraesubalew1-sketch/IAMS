package et.edu.dbu.iams.server.servlet.provisioning;

import et.edu.dbu.iams.contracts.CancelReservationRequest;
import et.edu.dbu.iams.contracts.ExpireDueReservationsResponse;
import et.edu.dbu.iams.contracts.ExtendReservationRequest;
import et.edu.dbu.iams.contracts.ProvisionReservationState;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;

public class ProvisionReservationsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segs = ProvisionRequestsServlet.segments(req, "/api/v1/provision-reservations");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        if (segs.length == 0) {
            Instant expiringBefore = null;
            String expParam = req.getParameter("expiringBefore");
            if (expParam != null && !expParam.isBlank()) {
                try {
                    expiringBefore = Instant.parse(expParam.trim());
                } catch (DateTimeParseException ex) {
                    throw ApiException.validation("expiringBefore must be ISO-8601 UTC instant.");
                }
            }
            writeJson(resp, HttpServletResponse.SC_OK,
                    services.provisionReservationService().listReservations(
                            principal,
                            ProvisionRequestsServlet.parseOptionalLong(req.getParameter("requestId"), "requestId"),
                            ProvisionRequestsServlet.parseOptionalLong(req.getParameter("lineId"), "lineId"),
                            ProvisionRequestsServlet.parseOptionalLong(req.getParameter("departmentId"), "departmentId"),
                            ProvisionRequestsServlet.parseOptionalEnum(req.getParameter("state"), ProvisionReservationState.class, "state"),
                            expiringBefore,
                            ProvisionRequestsServlet.parseOptionalInt(req.getParameter("page"), 0),
                            ProvisionRequestsServlet.parseOptionalInt(req.getParameter("size"), 25),
                            requestId(req)));
            return;
        }
        if (segs.length == 1) {
            long resId = ServletSupport.parsePositiveId(segs[0], "reservationId");
            writeJson(resp, HttpServletResponse.SC_OK,
                    services.provisionReservationService().getReservationDetail(principal, resId, requestId(req)));
            return;
        }
        throw ApiException.notFound("Reservation endpoint not found.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segs = ProvisionRequestsServlet.segments(req, "/api/v1/provision-reservations");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        if (segs.length == 1 && "expire-due".equals(segs[0])) {
            services.authorizationService().requireAuthorized(
                    principal, Permission.ORG_POLICY_MANAGE, ResourceScope.global(),
                    SeparationOfDutiesContext.none(), "PROVISION_RESERVATION", "EXPIRE_DUE", requestId(req));
            int batchSize = ProvisionRequestsServlet.parseOptionalInt(req.getParameter("batchSize"), 100);
            ExpireDueReservationsResponse result =
                    services.provisionReservationService().expireDueReservations(batchSize, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, result);
            return;
        }
        if (segs.length == 2) {
            long resId = ServletSupport.parsePositiveId(segs[0], "reservationId");
            switch (segs[1]) {
                case "extend" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionReservationService().extendReservation(
                                principal, resId, readJson(req, ExtendReservationRequest.class), requestId(req)));
                case "cancel" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionReservationService().cancelReservation(
                                principal, resId, readJson(req, CancelReservationRequest.class), requestId(req)));
                default -> throw ApiException.notFound("Reservation action not found.");
            }
            return;
        }
        throw ApiException.notFound("Reservation endpoint not found.");
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }
}
