package ua.obs.nbu.application;

import tools.jackson.databind.JsonNode;

/** Port to the National Bank's open data. Paths are fixed by the application, never supplied by callers. */
public interface NbuOpenData {
    /** JSON document at a path relative to the National Bank's origin. */
    JsonNode get(String path);
}
