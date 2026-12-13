import { handle } from "../../../lib/service.js";

// POST /api/souls itself (the catch-all route needs at least one segment).
export const onRequest = (context) => handle(context.request, context.env);
