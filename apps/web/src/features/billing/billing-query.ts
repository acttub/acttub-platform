import { queryOptions } from "@tanstack/react-query";

import { fetchBillingMe } from "@/lib/api/v2/billing";

export const billingQuery = queryOptions({
  queryKey: ["billing", "me"],
  queryFn: ({ signal }) => fetchBillingMe(signal),
  staleTime: 30_000,
});
