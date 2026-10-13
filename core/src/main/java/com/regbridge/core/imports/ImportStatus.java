package com.regbridge.core.imports;

/** State of an import batch (native enum import_status, V7). Final once decided. */
public enum ImportStatus {
	pending, confirmed, rejected, cancelled
}
