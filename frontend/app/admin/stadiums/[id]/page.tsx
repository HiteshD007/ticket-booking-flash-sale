import { StadiumEditor } from "@/components/admin/stadium-form";

export default async function EditStadiumPage({ params }: { params: Promise<{ id: string }> }) {
  return <StadiumEditor id={(await params).id} />;
}
