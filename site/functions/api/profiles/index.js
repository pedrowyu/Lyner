import { handleProfiles } from "../../../lib/profiles.js";

export const onRequest = (context) => handleProfiles(context.request, context.env);
