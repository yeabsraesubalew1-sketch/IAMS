package et.edu.dbu.iams.server.bootstrap;

import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Application lifecycle listener responsible for loading external configuration,
 * initializing the backend database connection pool, and releasing resources on shutdown.
 */
@WebListener
public class AppBootstrapListener implements ServletContextListener {

    public static final String CONFIG_ATTR = "iams.serverConfig";
    public static final String DB_MANAGER_ATTR = "iams.databaseManager";
    public static final String SERVICES_ATTR = "iams.serverServices";

    private static final Logger log = LoggerFactory.getLogger(AppBootstrapListener.class);

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        ServletContext context = sce.getServletContext();
        ServerConfig config = ServerConfig.load();
        context.setAttribute(CONFIG_ATTR, config);
        log.info("Starting {} ({})", config.serviceName(), config);

        DatabaseManager databaseManager = DatabaseManager.initialize(config);
        context.setAttribute(DB_MANAGER_ATTR, databaseManager);

        if (config.isDatabaseConfigured()) {
            try {
                ServerServices services = ServerServices.createDefault(config, databaseManager);
                context.setAttribute(SERVICES_ATTR, services);
                log.info("IAMS backend application services initialized.");
            } catch (RuntimeException ex) {
                log.error("Failed to initialize backend services; protected endpoints will fail closed.", ex);
            }
        } else {
            log.warn("Database is unconfigured; M01 services deferred until DB configuration is provided.");
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        ServletContext context = sce.getServletContext();
        Object attr = context.getAttribute(DB_MANAGER_ATTR);
        if (attr instanceof DatabaseManager databaseManager) {
            databaseManager.close();
        }
        try {
            com.mysql.cj.jdbc.AbandonedConnectionCleanupThread.checkedShutdown();
        } catch (Throwable ex) {
            log.debug("MySQL cleanup thread shutdown notice: {}", ex.getMessage());
        }
        ClassLoader appClassLoader = getClass().getClassLoader();
        java.util.Enumeration<java.sql.Driver> drivers = java.sql.DriverManager.getDrivers();
        while (drivers.hasMoreElements()) {
            java.sql.Driver driver = drivers.nextElement();
            if (driver.getClass().getClassLoader() == appClassLoader) {
                try {
                    java.sql.DriverManager.deregisterDriver(driver);
                } catch (java.sql.SQLException ex) {
                    log.warn("Failed to deregister JDBC driver on shutdown.", ex);
                }
            }
        }
        log.info("IAMS backend application shutdown complete.");
    }

    public static ServerConfig getConfig(ServletContext context) {
        Object attr = context.getAttribute(CONFIG_ATTR);
        return attr instanceof ServerConfig cfg ? cfg : null;
    }

    public static DatabaseManager getDatabaseManager(ServletContext context) {
        Object attr = context.getAttribute(DB_MANAGER_ATTR);
        return attr instanceof DatabaseManager db ? db : null;
    }

    public static ServerServices getServices(ServletContext context) {
        Object attr = context.getAttribute(SERVICES_ATTR);
        return attr instanceof ServerServices services ? services : null;
    }
}
