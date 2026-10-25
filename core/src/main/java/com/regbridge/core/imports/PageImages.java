package com.regbridge.core.imports;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * One page of a stored PDF as a PNG image, so a reviewer can compare proposed requirement text with the page as
 * printed (PDFBox, local). Rendering is viewing, which a PDF that forbids extracting text still allows as long as it
 * allows printing; a PDF that forbids printing is not rendered.
 */
public final class PageImages {

	/** Sharp enough to read footnotes on a laptop screen; a page is a few hundred kB. */
	static final float DPI = 110f;

	private PageImages() {
	}

	public static byte[] png(byte[] content, String contentType, int pageNumber) {
		if (!"application/pdf".equals(contentType)) {
			throw new PageImageNotAvailableException("Only PDF documents have page images; this one is " + contentType + ".");
		}
		try (PDDocument document = Loader.loadPDF(content)) {
			if (pageNumber < 1 || pageNumber > document.getNumberOfPages()) {
				throw new DocumentPageNotFoundException(pageNumber, document.getNumberOfPages());
			}
			if (!document.getCurrentAccessPermission().canPrint()) {
				throw new PageImageNotAvailableException("The PDF's own permissions forbid printing, so its pages are not "
						+ "rendered as images.");
			}
			BufferedImage image = new PDFRenderer(document).renderImageWithDPI(pageNumber - 1, DPI, ImageType.RGB);
			ByteArrayOutputStream png = new ByteArrayOutputStream();
			ImageIO.write(image, "png", png);
			return png.toByteArray();
		}
		catch (IOException ex) {
			throw new PageImageNotAvailableException("The PDF could not be read (damaged, or it needs a password to open).");
		}
	}
}
