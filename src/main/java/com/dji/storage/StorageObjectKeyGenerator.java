package com.dji.storage;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.function.Supplier;

/** Generates storage keys compatible with the historical OSS layout. */
public class StorageObjectKeyGenerator {

    public static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final Clock clock;
    private final ZoneId zoneId;
    private final Supplier<String> idSupplier;

    public StorageObjectKeyGenerator() {
        this(Clock.systemUTC(), DEFAULT_ZONE, () -> UUID.randomUUID().toString());
    }

    public StorageObjectKeyGenerator(Clock clock, ZoneId zoneId, Supplier<String> idSupplier) {
        this.clock = clock;
        this.zoneId = zoneId;
        this.idSupplier = idSupplier;
    }

    public String generate(String originalFilename) {
        String extension = extensionOf(originalFilename);
        String datePath = DATE_FORMAT.format(Instant.now(clock).atZone(zoneId));
        return datePath + "/" + idSupplier.get() + extension;
    }

    private String extensionOf(String originalFilename) {
        if (originalFilename == null) {
            return "";
        }
        int dot = originalFilename.lastIndexOf('.');
        return dot >= 0 ? originalFilename.substring(dot) : "";
    }
}
