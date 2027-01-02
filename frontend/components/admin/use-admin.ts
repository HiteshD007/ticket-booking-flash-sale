"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { adminApi } from "@/lib/api/admin";

/** A write, followed by a reload of everything the admin pages show: one change often shows in several places. */
export function useAdminSave<V, R>(save: (v: V) => Promise<R>, done: string, after?: (result: R) => void) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: save,
    onSuccess: async (result) => {
      toast.success(done);
      after?.(result); // first: after a delete we leave the page, and its data must not be asked for again
      await queryClient.invalidateQueries({ queryKey: ["admin"] });
    },
  });
}

export const useStadiums = () => useQuery({ queryKey: ["admin", "stadiums"], queryFn: adminApi.stadiums });
