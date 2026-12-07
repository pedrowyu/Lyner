import { handleProfiles } from "../../../lib/profiles.js";

// Every /api/profiles/* request goes to the profiles service (see lib/profiles.js).
export const onRequest = (context) => handleProfiles(context.request, context.env);
