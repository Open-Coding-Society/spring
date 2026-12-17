package com.open.spring.mvc.calls.privacy;

import java.io.IOException;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallException;

/**
 * The data sheet as Spring serves it: docs/data-inventory.yml, read and checked the first time someone asks
 * and kept from then on, since it changes only with a new build. A sheet that is missing or broken is never
 * kept: each ask tries again and is told 503 PRIVACY_SHEET_UNAVAILABLE meanwhile, and the warning says once
 * which file was read and why it failed.
 */
@Component
public class DataInventorySource {

    private static final Logger logger = LoggerFactory.getLogger(DataInventorySource.class);

    private final Path file;
    private volatile DataInventory sheet;
    private volatile boolean warned;

    @Autowired
    public DataInventorySource() {
        this(Path.of(DataInventory.FILE));
    }

    /** With the file to read: a test's sheet. */
    DataInventorySource(Path file) {
        this.file = file;
    }

    public DataInventory current() {
        DataInventory read = sheet;
        if (read != null) {
            return read;
        }
        synchronized (this) {
            if (sheet == null) {
                sheet = load();
            }
            return sheet;
        }
    }

    private DataInventory load() {
        try {
            return DataInventory.read(file);
        } catch (IOException | IllegalArgumentException e) {
            if (!warned) {
                warned = true;
                logger.warn("The calls data sheet {} can't be served: {}", file.toAbsolutePath(), e.getMessage());
            }
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "PRIVACY_SHEET_UNAVAILABLE");
        }
    }
}
