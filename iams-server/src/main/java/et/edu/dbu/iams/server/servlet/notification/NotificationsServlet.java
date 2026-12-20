package et.edu.dbu.iams.server.servlet.notification;

import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

public class NotificationsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        boolean unreadOnly = Boolean.parseBoolean(req.getParameter("unreadOnly"));
        int page = parseInt(req.getParameter("page"), 0);
        int size = parseInt(req.getParameter("size"), 50);
        writeJson(resp, HttpServletResponse.SC_OK,
                services.notificationService().listMine(principal, unreadOnly, page, size));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        String rel = AuthenticationFilter.relativePath(req);
        if ("/api/v1/notifications/read-all".equals(rel)) {
            int updated = services.notificationService().markAllRead(principal);
            writeJson(resp, HttpServletResponse.SC_OK, Map.of("markedRead", updated));
            return;
        }
        String prefix = "/api/v1/notifications/";
        if (rel.startsWith(prefix) && rel.endsWith("/read")) {
            String idPart = rel.substring(prefix.length(), rel.length() - "/read".length());
            long id = ServletSupport.parsePositiveId(idPart, "notificationId");
            services.notificationService().markRead(principal, id);
            writeJson(resp, HttpServletResponse.SC_OK, Map.of("notificationId", id, "acknowledged", true));
            return;
        }
        throw ApiException.notFound("Notification endpoint not found.");
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    private static int parseInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try { return Integer.parseInt(raw.trim()); } catch (NumberFormatException ex) { return fallback; }
    }
}
