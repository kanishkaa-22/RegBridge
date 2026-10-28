import { useState } from "react";
import {
  ActionIcon, Alert, Anchor, Button, Card, Checkbox, FileInput, Group, Select, Stack, Text, Textarea, TextInput, Title,
} from "@mantine/core";
import { IconTrash } from "@tabler/icons-react";
import { Link, useNavigate } from "react-router";
import { $api, fetchClient } from "../api/client";
import { isProblem, problemMember, problemName } from "../api/problem";
import type { components } from "../api/schema";
import { useAuth } from "../auth/AuthProvider";
import { can } from "../auth/permissions";
import { must } from "../components/dialogs";
import { extractionText } from "../imports/verbatim";
import { ProblemAlert } from "../components/ProblemAlert";
import { GuideButton, Term } from "../help/PageGuide";
import { PAGE_GUIDES } from "../help/pageGuides";

type DocumentItem = components["schemas"]["DocumentItem"];
interface Row {
  key: number;
  section: string;
  verbatimText: string;
  /** The maker corrected OCR errors in this text against the page image (documents with OCR pages only). */
  correctedFromOcr?: boolean;
}

/** A date picked in India (YYYY-MM-DD) as the instant it starts there, for the API (UTC). */
export function indiaMidnight(date: string): string {
  return new Date(`${date}T00:00:00+05:30`).toISOString();
}

/** Retire sections, one per line; blank lines dropped, each trimmed. */
export function retireList(text: string): string[] {
  return text.split("\n").map((line) => line.trim()).filter((line) => line !== "");
}

/**
 * A new import in two steps: upload the regulation document (stored with its SHA-256; the same bytes again point to
 * the stored copy), then the batch: the existing regulation it amends, one row per section with its verbatim text,
 * and the sections to retire. Creating the batch changes nothing yet: a second reviewer confirms it on its page.
 * (Creating a new regulation and the renumbering field are cut from the UI; see Open items.)
 */
export function NewImportPage() {
  const { user } = useAuth();
  const navigate = useNavigate();
  const [file, setFile] = useState<File | null>(null);
  const [sourceUrl, setSourceUrl] = useState("");
  const [retrievedOn, setRetrievedOn] = useState("");
  const [uploadError, setUploadError] = useState<unknown>(null);
  const [uploading, setUploading] = useState(false);
  const [stored, setStored] = useState<Pick<DocumentItem, "id" | "fileName" | "sha256">
    & Partial<Pick<DocumentItem, "contentType" | "textExtraction" | "pageCount" | "ocrPages">> | null>(null);
  const [regulationId, setRegulationId] = useState<string | null>(null);
  const [rows, setRows] = useState<Row[]>([{ key: 1, section: "", verbatimText: "" }]);
  const [retire, setRetire] = useState("");
  const [createError, setCreateError] = useState<unknown>(null);
  const [creating, setCreating] = useState(false);
  const regulations = $api.useQuery("get", "/api/regulations", { params: { query: { page: 0, size: 100, sort: ["citation,asc"] } } });

  if (!can(user?.role, "review")) {
    return <Alert color="gray">Only reviewers start imports.</Alert>;
  }

  async function upload() {
    if (!file) {
      return;
    }
    setUploading(true);
    setUploadError(null);
    try {
      const uploaded = await must(fetchClient.POST("/api/documents", {
        params: { query: { sourceUrl: sourceUrl.trim() || undefined, retrievedAt: retrievedOn ? indiaMidnight(retrievedOn) : undefined } },
        body: { file: file as unknown as string },
        bodySerializer: (body) => {
          const form = new FormData();
          form.append("file", (body as { file: unknown }).file as Blob);
          return form;
        },
      }));
      setStored({ id: uploaded.id, fileName: uploaded.fileName, sha256: uploaded.sha256, contentType: uploaded.contentType,
        textExtraction: uploaded.textExtraction, pageCount: uploaded.pageCount, ocrPages: uploaded.ocrPages });
    } catch (failure) {
      setUploadError(failure);
    } finally {
      setUploading(false);
    }
  }

  const existing = isProblem(uploadError) && problemName(uploadError) === "document-already-exists"
    ? problemMember<string>(uploadError, "existingDocumentId") : undefined;
  const filled = rows.filter((row) => row.section.trim() !== "" || row.verbatimText.trim() !== "");
  const complete = filled.length + retireList(retire).length > 0
    && filled.every((row) => row.section.trim() !== "" && row.verbatimText.trim() !== "");

  async function create() {
    setCreating(true);
    setCreateError(null);
    try {
      const batch = await must(fetchClient.POST("/api/imports", {
        body: {
          documentId: stored!.id,
          regulationId,
          newRegulation: null,
          // verbatim: the text is sent exactly as entered (the server ignores whitespace-only differences)
          items: filled.map((row) => ({ section: row.section.trim(), verbatimText: row.verbatimText, page: null, new: null,
            matchRequirementId: null, correctedFromOcr: row.correctedFromOcr ? true : null, makerNote: null, context: [] })),
          retireSections: retireList(retire),
        },
      }));
      navigate(`/imports/${batch.id}`);
    } catch (failure) {
      setCreateError(failure);
    } finally {
      setCreating(false);
    }
  }

  const pendingBatch = isProblem(createError) && problemName(createError) === "import-pending-exists"
    ? problemMember<string>(createError, "pendingBatchId") : undefined;

  return (
    <Stack maw={1000}>
      <Anchor component={Link} to="/imports" size="sm">Back to the imports</Anchor>
      <Group gap="sm" align="center">
        <Title order={2}>New import</Title>
        <GuideButton id="newImport" example={PAGE_GUIDES.newImport.fallbackExample} />
      </Group>

      <Card withBorder>
        <Title order={4}>1. The regulation document</Title>
        {stored ? (
          <Text size="sm" mt="xs">
            Stored: <b>{stored.fileName}</b> (SHA-256 {stored.sha256?.slice(0, 12)}...).{" "}
            <Anchor href={`/api/documents/${stored.id}/content`} size="sm">Download</Anchor>
            <Text component="span" size="sm" c="dimmed" display="block">
              <Term page="newImport" term="Document id">Document id</Term>: {stored.id}
            </Text>
            {stored.textExtraction !== undefined && (
              <Text component="span" size="sm" c="dimmed" display="block">
                Text: {extractionText({ ...stored, sizeBytes: 0, sourceUrl: null, textExtraction: stored.textExtraction ?? null,
                  pageCount: stored.pageCount ?? null, contentType: stored.contentType ?? null })}
              </Text>
            )}
          </Text>
        ) : (
          <Stack gap="xs" mt="xs">
            <FileInput label="File" description="PDF, HTML or plain text, at most 20 MB" placeholder="Choose the file"
              accept=".pdf,.html,.htm,.txt,application/pdf,text/html,text/plain" value={file} onChange={setFile} clearable />
            <TextInput label="Source URL" description="Where the document was published" value={sourceUrl}
              onChange={(event) => setSourceUrl(event.currentTarget.value)} />
            <TextInput type="date" label="Retrieved on" value={retrievedOn}
              onChange={(event) => setRetrievedOn(event.currentTarget.value)} />
            <ProblemAlert error={uploadError} />
            {existing && (
              <Button variant="light" w="fit-content"
                onClick={() => setStored({ id: existing, fileName: file?.name ?? "the stored document", sha256: null })}>
                Use the stored document
              </Button>
            )}
            <Button w="fit-content" loading={uploading} disabled={!file} onClick={upload}>Upload</Button>
          </Stack>
        )}
      </Card>

      <Card withBorder style={stored ? undefined : { opacity: 0.5 }}>
        <Title order={4}>2. The batch</Title>
        <Stack gap="sm" mt="xs">
          <Select label="Regulation it amends" placeholder="Choose the regulation" required disabled={!stored}
            value={regulationId} onChange={setRegulationId} comboboxProps={{ withinPortal: true }}
            data={(regulations.data?.items ?? []).map((r) => ({ value: r.id, label: `${r.citation} - ${r.title ?? ""}` }))} />
          <Text size="sm" fw={500}>Sections in the document (verbatim)</Text>
          {rows.map((row, index) => (
            <Group key={row.key} align="flex-start" wrap="nowrap">
              <TextInput label={`Section ${index + 1}`} placeholder="e.g. Regulation 14(5)" w={200} disabled={!stored}
                value={row.section}
                onChange={(event) => {
                  const value = event.currentTarget.value;
                  setRows(rows.map((r) => (r.key === row.key ? { ...r, section: value } : r)));
                }} />
              <Textarea label={`Verbatim text ${index + 1}`} autosize minRows={2} style={{ flex: 1 }} disabled={!stored}
                value={row.verbatimText}
                onChange={(event) => {
                  const value = event.currentTarget.value;
                  setRows(rows.map((r) => (r.key === row.key ? { ...r, verbatimText: value } : r)));
                }} />
              {(stored?.ocrPages ?? 0) > 0 && (
                <Checkbox mt={28} label="Corrected from OCR" checked={row.correctedFromOcr ?? false}
                  description="Typed as printed on the page image"
                  onChange={(event) => {
                    const checked = event.currentTarget.checked;
                    setRows(rows.map((r) => (r.key === row.key ? { ...r, correctedFromOcr: checked } : r)));
                  }} />
              )}
              <ActionIcon mt={26} variant="subtle" color="gray" aria-label={`Remove section ${index + 1}`}
                disabled={!stored || rows.length === 1} onClick={() => setRows(rows.filter((r) => r.key !== row.key))}>
                <IconTrash size={16} />
              </ActionIcon>
            </Group>
          ))}
          <Button variant="subtle" w="fit-content" disabled={!stored}
            onClick={() => setRows([...rows, { key: Math.max(...rows.map((r) => r.key)) + 1, section: "", verbatimText: "" }])}>
            Add a section
          </Button>
          <Textarea label="Retire sections" description="Sections that stop being current, one per line (optional)"
            autosize minRows={2} disabled={!stored} value={retire} onChange={(event) => setRetire(event.currentTarget.value)} />
          <Text size="xs" c="dimmed">
            Sections of the regulation that are not listed stay current. Nothing changes until a second reviewer confirms
            the import on its page.
          </Text>
          <ProblemAlert error={createError} />
          {pendingBatch && <Anchor component={Link} to={`/imports/${pendingBatch}`} size="sm">Open the pending import</Anchor>}
          <Button w="fit-content" loading={creating} disabled={!stored || !regulationId || !complete} onClick={create}>
            Create import
          </Button>
        </Stack>
      </Card>
    </Stack>
  );
}
