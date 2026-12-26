"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import Link from "next/link";
import { useEffect } from "react";
import { toast } from "sonner";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { api } from "@/lib/api/client";
import type { WaitingRoomPlace } from "@/lib/api/types";
import { useSession } from "@/lib/api/use-session";
import { formatCountdown, formatDateTime } from "@/lib/format";
import { loginUrl } from "@/lib/login-redirect";
import { useMillisLeft } from "@/lib/use-millis-left";
import { nextPollMs } from "@/lib/waiting-room";

/** Shows the seat map (children) only when it's the user's turn. Just for guidance: the server checks at checkout. */
export function WaitingRoom({ matchId, children }: { matchId: string; children: React.ReactNode }) {
  const { data: room, isError } = useQuery({
    queryKey: ["waiting-room", matchId],
    queryFn: () => api.waitingRoom(matchId),
    refetchInterval: 60_000, // the admin can switch it on or off at any time
  });
  if (!room) return isError ? children : <Skeleton className="mt-6 h-[28rem]" />;
  return room.enabled ? <Queue matchId={matchId} opensAt={room.opensAt!}>{children}</Queue> : children;
}

function Queue({ matchId, opensAt, children }: { matchId: string; opensAt: string; children: React.ReactNode }) {
  const session = useSession();
  const queryClient = useQueryClient();
  const key = ["waiting-place", matchId];
  const { data: place, error } = useQuery({
    queryKey: key,
    queryFn: () => api.waitingPlace(matchId),
    enabled: session.status === "signed-in",
    refetchInterval: (q) => nextPollMs(q.state.status === "error" ? undefined : q.state.data),
    refetchIntervalInBackground: true, // people wait in another tab; asking is also what keeps an admitted user's place
  });
  const join = useMutation({
    mutationFn: () => api.joinWaitingRoom(matchId),
    onSuccess: (p) => queryClient.setQueryData(key, p),
    onError: (e) => toast.error(e.message),
  });

  const admitted = place?.state === "ADMITTED";
  useEffect(() => {
    if (!admitted) return;
    const title = document.title;
    document.title = "It's your turn!"; // visible while the tab is in the background
    return () => { document.title = title; };
  }, [admitted]);

  if (session.status === "signed-out") {
    return (
      <Box title="This match has a waiting room" text="Many people want these seats, so we let them in group by group. Log in to get a place.">
        <Opens at={opensAt} />
        <Link href={loginUrl(`/match/${matchId}`)} className={buttonVariants({ size: "lg" })}>Log in to join</Link>
      </Box>
    );
  }
  if (!place) return error ? <Box title="The waiting room is briefly unavailable" text="We keep trying. If you had a place, you still have it." /> : <Skeleton className="mt-6 h-60" />;

  if (place.state === "NO_ROOM") return children;
  if (admitted) {
    return (
      <>
        <TimeLeft until={place.shoppingUntil!} />
        {children}
      </>
    );
  }
  if (place.state === "WAITING") return <Waiting place={place} />;
  return (
    <Box title="This match has a waiting room" text="Many people want these seats, so we let them in group by group. When it's your turn, you get a few minutes to pick your seats.">
      <Opens at={opensAt} />
      <Button size="lg" disabled={join.isPending} onClick={() => join.mutate()}>Join the queue</Button>
    </Box>
  );
}

function Waiting({ place }: { place: WaitingRoomPlace }) {
  if (place.ahead === null) {
    return (
      <Box title="You're in" text="Everyone who joins before the start gets a random place, so there's no need to refresh or hurry.">
        <Opens at={place.opensAt!} />
        <p className="text-sm text-muted-foreground">{place.waiting.toLocaleString("en-IN")} waiting</p>
      </Box>
    );
  }
  return (
    <Box title={place.ahead === 0 ? "You're next" : "You're in the queue"} text="Keep this page open. The seat map opens by itself when it's your turn.">
      <p aria-live="polite"><strong className="text-4xl tabular-nums" data-testid="people-ahead">{place.ahead.toLocaleString("en-IN")}</strong> ahead of you</p>
      <p className="text-sm text-muted-foreground">Refreshing doesn&apos;t change your place.</p>
    </Box>
  );
}

function Opens({ at }: { at: string }) {
  const left = useMillisLeft()(at);
  if (left <= 0) return null;
  return <p>Opens {left < 3_600_000 ? <>in <strong className="tabular-nums">{formatCountdown(left)}</strong></> : formatDateTime(at)}</p>;
}

function TimeLeft({ until }: { until: string }) {
  const left = useMillisLeft()(until);
  return (
    <p className="mt-6 rounded-md bg-seat-available/10 px-3 py-2 text-sm">
      <strong>It&apos;s your turn.</strong> Check out within <strong className="tabular-nums" data-testid="shopping-time">{formatCountdown(left)}</strong>, or your place goes to the next person.
    </p>
  );
}

function Box({ title, text, children }: { title: string; text: string; children?: React.ReactNode }) {
  return (
    <Card className="mx-auto mt-10 max-w-lg text-center">
      <CardHeader><CardTitle><h2>{title}</h2></CardTitle><CardDescription>{text}</CardDescription></CardHeader>
      {children && <CardContent className="space-y-4">{children}</CardContent>}
    </Card>
  );
}
