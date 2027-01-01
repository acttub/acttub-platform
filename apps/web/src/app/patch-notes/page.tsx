import { PatchNotes } from "@/features/patch-notes/patch-notes";
import { PageShell } from "@/features/site/page-shell";
import { buildPatchNotesMetadata } from "@/lib/seo/site-metadata";

export const metadata = buildPatchNotesMetadata();

export default function PatchNotesPage() {
  return (
    <PageShell current="home">
      <PatchNotes />
    </PageShell>
  );
}
