import type { components } from "../api/schema";

type Item = components["schemas"]["ImportBatchDetailItem"];
type DocumentRef = components["schemas"]["DocumentRef"];

export const VERBATIM_COLOR: Record<string, string> = { found: "green", not_found: "red", not_checked: "yellow" };

/** The verbatim check's badge: "found on page 142", "found on pages 101-102", "not found", "not checked". */
export function verbatimLabel(item: Item): string {
  const verbatim = item.verbatim;
  if (!verbatim?.status) {
    return "-";
  }
  if (verbatim.status === "found") {
    if (item.page == null) {
      return "found";
    }
    return verbatim.pageTo != null && verbatim.pageTo !== item.page
      ? `found on pages ${item.page}-${verbatim.pageTo}` : `found on page ${item.page}`;
  }
  return verbatim.status === "not_found" ? "not found" : "not checked";
}

/** The check could not confirm this item's text: the confirming reviewer signs it off with a reason. */
export function needsSignOff(item: Item): boolean {
  return item.verbatim?.status === "not_found" || item.verbatim?.status === "not_checked";
}

/** Page images exist for PDFs whose page count is known. */
export function pageImageUrl(document: DocumentRef | null | undefined, page: number | null | undefined): string | null {
  if (!document || page == null || document.contentType !== "application/pdf" || document.pageCount == null
    || page < 1 || page > document.pageCount) {
    return null;
  }
  return `/api/documents/${document.id}/pages/${page}/image`;
}

/** What extracting the document's text gave, in words, for the document line. */
export function extractionText(document: DocumentRef | null | undefined): string {
  const pages = document?.pageCount != null ? ` (${document.pageCount} page${document.pageCount === 1 ? "" : "s"})` : "";
  switch (document?.textExtraction) {
    case "extracted":
      return `text extracted${pages}: every section is checked against it`;
    case "not_permitted":
      return `the PDF's own permissions forbid extracting its text${pages}: every section is compared with the pages by eye`;
    case "not_supported":
      return "no pages to extract text from (HTML): every section is compared with the document by eye";
    case "failed":
      return "the file could not be read: every section is compared with the document by eye";
    default:
      return "stored before text extraction existed: sections are not checked automatically";
  }
}
