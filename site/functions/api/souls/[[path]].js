import { handle } from "../../../lib/service.js";

// Every /api/souls/* request goes to the Souls service (see lib/service.js).
export const onRequest = (context) => handle(context.request, context.env);
