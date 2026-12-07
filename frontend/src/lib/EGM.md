# Library Utilities (`lib`)

## Overview
Shared pure utility functions for the frontend application. Currently provides Tailwind CSS class-name merging.

## Interface
- `[utils.js:cn]` — Merges conditional class values via `clsx` and resolves Tailwind CSS utility conflicts via `tailwind-merge`.

## Invariants
- `[utils.js:cn]` accepts arbitrary `clsx`-compatible inputs (strings, arrays, objects, falsy values) and always returns a single string.

## Side Effects
- None (pure function, no DOM, storage, or network access).

## Verification
- Run: `npm run build` (from `frontend/`)
