import { handleGroups } from "../../../lib/groups.js";

// Every /api/groups/* request goes to the collaborative playlists service (see lib/groups.js).
export const onRequest = (context) => handleGroups(context.request, context.env);
