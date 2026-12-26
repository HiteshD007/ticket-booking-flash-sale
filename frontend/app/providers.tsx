"use client";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { Toaster } from "@/components/ui/sonner";
import { ApiError } from "@/lib/api/client";
import { getSession, startSession, subscribe } from "@/lib/api/session";

export function Providers({ children }: { children: React.ReactNode }) {
  // useState, not a module constant: on the server a constant would be shared between all users' requests.
  const [client] = useState(() => new QueryClient({
    defaultOptions: {
      queries: {
        // A 4xx gives the same answer next time; only retry what can recover.
        retry: (count, e) => count < 2 && !(e instanceof ApiError && e.status >= 400 && e.status < 500),
      },
    },
  }));
  useEffect(startSession, []);
  // The next person on this computer must not see the last one's bookings.
  useEffect(() => subscribe(() => {
    if (getSession().status !== "signed-out") return;
    client.removeQueries({ queryKey: ["bookings"] });
    client.removeQueries({ queryKey: ["booking"] });
    client.removeQueries({ queryKey: ["waiting-place"] });
  }), [client]);
  return (
    <QueryClientProvider client={client}>
      {children}
      <Toaster theme="light" position="top-center" />
    </QueryClientProvider>
  );
}
