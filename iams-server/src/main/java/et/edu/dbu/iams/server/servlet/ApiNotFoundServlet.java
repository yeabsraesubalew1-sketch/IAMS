package et.edu.dbu.iams.server.servlet;

import et.edu.dbu.iams.server.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Fallback servlet under {@code /api/v1/*} returning structured HTTP 404 JSON responses
 * for unknown API routes regardless of HTTP method.
 */
public class ApiNotFoundServlet extends BaseApiServlet {

    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp)
            throws jakarta.servlet.ServletException, java.io.IOException {
        try {
            throw ApiException.notFound("The requested API endpoint does not exist.");
        } catch (ApiException ex) {
            et.edu.dbu.iams.server.error.ErrorResponseWriter.write(resp, ex, requestId(req));
        }
    }
}
