# Institutional Asset Management System (IAMS)

An auditable client-server platform for managing institutional physical assets across their full operational lifecycle: acquisition, dual-mode registration (individually tracked assets and movement-based quantity stock), allocations and transfers, two-stage resource provisioning, temporary borrowing, physical verification, incident/maintenance management, and controlled disposal.

## Specification

- Requirements baseline: [IAMS-SRS-2026.pdf](./IAMS-SRS-2026.pdf) (Project Code: `IAMS-SRS-2026`, aligned with ISO/IEC/IEEE 29148:2018)

## Target Runtime Stack

- **Desktop Client:** JavaFX 21 on JDK 21 LTS
- **Application Server:** Apache Tomcat 10.1 (Jakarta Servlet 6.0) on JDK 21 LTS
- **Database:** MySQL 8.0+ (InnoDB storage engine)
- **Reporting & Charts (Phase 2):** JasperReports 6.21+ (PDF & RFC 4180 CSV) and JFreeChart 1.5+
- **Build Tool:** Apache Maven 3.9+
