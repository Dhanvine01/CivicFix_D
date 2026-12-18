# CivicFix

CivicFix is an Android application and REST API for reporting civic issues, managing department work, and viewing geographic performance reports through CivicLens.

## Project layout

```text
civicfix-app/                         Kotlin and XML Android application
civicfix-backend-system/
  backend/                            Node.js and Express API
    config/                           Environment and PostgreSQL connection setup
    routes/ controllers/ services/   API routing and business logic
    migrations/                       Versioned PostgreSQL migrations
    cv/                               Image privacy processing
    tests/                            Automated tests
  database/                           Initial schema, indexes and reference data
```

The Android app uses MVVM, Retrofit, OkHttp, Moshi and MapLibre. The backend uses PostgreSQL, JWT authentication, role based access, and scheduled escalation checks.

## Backend setup

Install Node.js 18 or newer and PostgreSQL 14 or newer. Create a PostgreSQL database and a user with access to it. From `civicfix-backend-system/backend` run the following commands.

```sh
npm ci
cp .env.example .env
```

On Windows, use `Copy-Item .env.example .env` instead of `cp`. Edit `.env` with your own database connection strings and a long random `JWT_SECRET`. Keep this file local. Gemini and Groq keys are optional server configuration for AI features.

Initialize a new database and start the API.

```sh
npm run db:init
npm run create-admin
npm start
```

The admin command prompts for account details. To apply pending migrations to an initialized database, run `npm run db:migrate`. Review and back up an existing database before applying migrations.

Image privacy processing uses Python. Install its dependencies with `python -m pip install -r cv/requirements.txt`. The detector may download additional model weights on first use. Set `PRIVACY_PYTHON_BIN` in `.env` if the backend should use a specific Python executable.

## Android setup

Open `civicfix-app` in Android Studio and install the Android SDK requested by the project. The emulator defaults to `http://10.0.2.2:3000/` for the local API. For a physical device, use the app's server settings to enter the backend host's reachable address.

Debug builds use the standard Android debug signing key. Configure your own release signing outside the repository when distributing a release.

## Tests

The backend test runner uses `TEST_DATABASE_URL` or a database named `civicfix_test` derived from `DATABASE_URL`. Use an isolated test database. Some image audit suites are skipped when their optional image fixtures are absent. Those fixtures are excluded from this repository.

```sh
npm test
```

Android unit tests can be run from Android Studio or with `./gradlew testDebugUnitTest` in `civicfix-app`.

## Local files

Environment files, database backups, uploaded complaints, signing keys, build outputs and editor settings are excluded. Configure local credentials and create your own data before running the app.

Third party notices for bundled fonts and the YuNet model are in `third-party-licenses`.
