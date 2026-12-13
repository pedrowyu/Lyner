import { handleGroups } from "../../../lib/groups.js";

// POST /api/groups itself (the catch-all route needs at least one segment).
export const onRequest = (context) => handleGroups(context.request, context.env);
