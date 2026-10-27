package com.regbridge.core.imports;

/**
 * One page of a stored document's extracted text (GET /api/documents/{id}/pages).
 *
 * @param textSource where the text came from: the document's own text layer, an OCR layer over a scan, or none
 * @param text       the page's text in the document's content order, lines separated by \n; empty for none
 */
public record DocumentPageItem(int pageNumber, DocumentText.Source textSource, String text, boolean synthetic) {
}
