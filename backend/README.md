# UnplugPay Backend
Minimal NestJS backend exposing a health-check endpoint.

## Demo
Not available yet.

## Features
Added:
- [x] NestJS TypeScript backend
- [x] `GET /health` health-check endpoint

Planned:
- [ ] Application domain endpoints

## Tech stack
- NestJS
- TypeScript
- Node.js

## How to run
```bash
npm install
npm run start:dev
```

The API is available at `http://localhost:3000`. Check its health with:

```bash
curl http://localhost:3000/health
```

## API
### `GET /health`
Returns the current application status and server timestamp.

## Project structure
- `src/main.ts` — application bootstrap
- `src/app.module.ts` — root NestJS module
- `src/health/health.controller.ts` — health-check endpoint

## Author
P4tkry (https://github.com/P4tkry/)

## Licence
Copyright (c) 2026 Patryk Rusak

Permission is granted to use, copy, modify, and distribute this software 
for non-commercial purposes only.

Commercial use is strictly prohibited without permission.
