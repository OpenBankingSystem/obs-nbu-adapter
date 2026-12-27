package ua.obs.nbu.domain;

/** The revision is an opaque change marker and may be null. */
public record DirectoryInfo(String code, String name, String revision) { }
