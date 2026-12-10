# HireHub – Online Job Portal

HireHub is a Java-based web application that connects job seekers with employers through an online job portal. It provides separate role-based functionality for Admin, Employer, and Job Seeker users.

The project is built using Java 17, Java Servlets, JSP, JDBC, MySQL, Maven, and Apache Tomcat 9.

**GitHub Repository:** https://github.com/Umeshkumar9580/HireHub

**Live Application:** https://hirehub-d0l0.onrender.com/

---

## 1. Key Features

### Job Seeker
- User registration and login.
- Browse and search available jobs.
- Apply for job opportunities.
- Upload and manage resumes.
- Manage personal profile.
- Track submitted applications.

### Employer
- Employer registration and login.
- Create and manage job postings.
- View posted jobs.
- View applicants and application details.
- Access applicant resumes.

### Admin
- Role-based administrator access.
- Admin dashboard.

### Security and Backend
- Password hashing using PBKDF2-based password utilities.
- Role-based authentication and authorization.
- JDBC-based database operations.
- HikariCP database connection pooling.
- Centralized database connection management.
- Database lifecycle cleanup through a Servlet context listener.
- Safe database error logging to avoid exposing sensitive exception details.

---

## 2. Technology Stack

| Component | Technology |
|---|---|
| Programming Language | Java 17 |
| Backend | Java Servlets |
| Frontend | JSP, HTML, CSS, JavaScript |
| Database | MySQL 8 |
| Database Connectivity | JDBC |
| Connection Pooling | HikariCP 5.1.0 |
| Web Server | Apache Tomcat 9 |
| Build Tool | Apache Maven |
| Testing | JUnit 5 |
| Deployment | Docker, Render |
| Version Control | Git and GitHub |

---

## 3. Project Architecture

HireHub follows a layered architecture to separate application responsibilities.

- **Presentation Layer:** JSP pages, HTML, CSS and JavaScript.
- **Controller Layer:** Servlets handle HTTP requests and responses.
- **Service Layer:** Contains application business logic.
- **DAO Layer:** Handles database operations using JDBC.
- **Model Layer:** Represents users, jobs, applications and other entities.
- **Database Layer:** MySQL stores application data.

### Application Flow

```text
             User
              |
              v
        JSP / Frontend
              |
              v
        Java Servlets
              |
              v
        Service Layer
              |
              v
          DAO Layer
              |
              v
       HikariCP Pool
              |
              v
           MySQL
```

---

## 4. Database Design

Database name: `hirehub`

The database contains six main tables:

| Table | Purpose |
|---|---|
| users | Stores user account information and roles |
| employer_profiles | Stores employer and company details |
| job_seeker_profiles | Stores job seeker profile information |
| jobs | Stores job postings |
| resumes | Stores resume metadata and file paths |
| applications | Stores job application records |

The database schema is available at:

`docs/schema.sql`

The schema includes foreign-key relationships, unique constraints and indexes to support data integrity and common queries.

---

## 5. Project Structure

```text
HireHub/
│
├── docs/
│   └── schema.sql
│
├── src/
│   ├── main/
│   │   ├── java/com/hirehub/
│   │   │   ├── dao/
│   │   │   ├── exception/
│   │   │   ├── filter/
│   │   │   ├── model/
│   │   │   ├── service/
│   │   │   ├── servlet/
│   │   │   └── util/
│   │   │
│   │   ├── resources/
│   │   │   └── db.properties.example
│   │   │
│   │   └── webapp/
│   │       ├── WEB-INF/
│   │       ├── admin/
│   │       ├── employer/
│   │       ├── seeker/
│   │       ├── css/
│   │       ├── js/
│   │       └── JSP pages
│   │
│   └── test/
│       └── java/com/hirehub/
│           ├── dao/
│           ├── model/
│           ├── service/
│           └── util/
│
├── Dockerfile
├── pom.xml
├── .gitignore
└── README.md
```

---

## 6. Requirements

Install the following before running the project:

- JDK 17 or later.
- Apache Maven 3.8 or later.
- MySQL 8.
- Apache Tomcat 9 for local WAR deployment.
- IntelliJ IDEA (recommended).

---

## 7. Database Configuration

### Step 1: Create the Database

Start your MySQL server and execute:

```sql
SOURCE docs/schema.sql;
```

Alternatively, execute `docs/schema.sql` using MySQL Workbench.

### Step 2: Configure Database Credentials

Copy:

`src/main/resources/db.properties.example`

to:

`src/main/resources/db.properties`

Configure your local database credentials using the property names supported by the application:

```properties
db.url=jdbc:mysql://localhost:3306/hirehub
db.username=root
db.password=YOUR_MYSQL_PASSWORD
```

Do not commit `db.properties` or real database credentials to GitHub.

### Environment Variables

For cloud deployment, the application supports database configuration through environment variables:

| Variable | Description |
|---|---|
| DB_URL | Complete JDBC connection URL |
| DB_USER | Database username |
| DB_PASSWORD | Database password |
| DB_HOST | Database hostname |
| DB_PORT | Database port |
| DB_NAME | Database name |
| DB_SSL_MODE | Database SSL mode |

`DB_URL` can be used instead of configuring the individual host, port and database name variables.

---

## 8. Build and Run the Project

### Step 1: Clone the Repository

```bash
git clone https://github.com/Umeshkumar9580/HireHub.git
```

### Step 2: Open the Project

Open the cloned HireHub folder in IntelliJ IDEA.

### Step 3: Build the Application

From the project root, execute:

```bash
mvn clean package
```

### Step 4: Deploy on Apache Tomcat 9

1. Configure Apache Tomcat 9 in IntelliJ IDEA.
2. Build the project using Maven.
3. Select the generated WAR file:

```text
target/HireHub.war
```

4. Deploy the WAR file on Tomcat.
5. Start the server.

### Step 5: Open the Application

```text
http://localhost:8080/HireHub/
```

---

## 9. Testing

HireHub uses JUnit 5 for automated testing.

Run all tests using:

```bash
mvn clean test
```

Build the complete WAR and execute the test suite using:

```bash
mvn clean package
```

The verified Review 2 build completed successfully with **88 tests passed, 0 failures and 0 errors**.

The test suite includes coverage for:

- DAO database operations.
- Database connection pooling.
- Database lifecycle cleanup.
- Password utility functionality.
- CSRF utility functionality.
- Model and service-layer functionality.

Additional integration and security testing of authorization boundaries, resume access and complete application workflows should be verified separately.

---

## 10. Database Connection Management

HireHub uses HikariCP for database connection pooling.

Key implementation points:

- Centralized connection management through `DBConnection`.
- Reusable pooled database connections.
- Configurable connection pool settings.
- Environment-based configuration for deployment.
- Controlled connection pool shutdown.
- Servlet context listener for database resource cleanup.

This approach helps improve database resource management and application reliability.

---

## 11. Deployment

The repository includes a Dockerfile for building and deploying the application.

The Docker configuration:

1. Uses Maven with Java 17 to build the WAR.
2. Uses Apache Tomcat 9 as the runtime image.
3. Deploys the generated WAR as the ROOT application.
4. Exposes port 8080.

The application is configured for deployment on Render with a compatible MySQL database.

**Live Application:** https://hirehub-d010.onrender.com

Cloud deployment requires valid database environment variables and an accessible MySQL database.

---

## 12. Security Notes

- Never commit database passwords, private configuration files or production credentials.
- Change any sample administrator credentials before production use.
- Existing legacy credentials must be securely migrated and rotated before removing legacy password compatibility.
- Use HTTPS for production deployment.
- Review authorization and resume ownership checks before exposing sensitive user documents.
- Avoid returning raw SQL exceptions or stack traces to end users.

---

## 13. Future Improvements

- Additional integration and end-to-end security tests.
- Stronger resume access verification.
- Removal of legacy plaintext password compatibility after credential migration.
- Improved administrator management features.
- Email notifications for application status updates.
- Advanced job filtering and search.

---

## 14. Project Information

**Project Name:** HireHub – Online Job Portal  
**Project Type:** Java Web Application  
**Programming Language:** Java 17  
**Database:** MySQL  
**Build Tool:** Maven  
**Server:** Apache Tomcat 9  

**GitHub:** https://github.com/Umeshkumar9580/HireHub  
**Live Demo:** https://hirehub-d010.onrender.com

---

*Developed as an academic project to demonstrate Java web development, database integration, layered application architecture, authentication, and software testing.*
