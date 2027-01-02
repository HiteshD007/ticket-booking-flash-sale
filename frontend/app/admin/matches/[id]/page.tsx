import { MatchEditor } from "@/components/admin/match-editor";

export default async function AdminMatchPage({ params }: { params: Promise<{ id: string }> }) {
  return <MatchEditor id={(await params).id} />;
}
