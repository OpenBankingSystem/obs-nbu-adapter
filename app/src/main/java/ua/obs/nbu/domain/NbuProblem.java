package ua.obs.nbu.domain;

/** Stable failure code without source content. */
public final class NbuProblem extends RuntimeException {
    public enum Kind { INVALID_REQUEST, NOT_FOUND, UNAVAILABLE, REJECTED }
    private final Kind kind;
    private NbuProblem(Kind kind, String code, Throwable cause) { super(code, cause); this.kind = kind; }

    public Kind kind() { return kind; }
    public String code() { return getMessage(); }

    public static NbuProblem invalid(String code) { return new NbuProblem(Kind.INVALID_REQUEST, code, null); }
    public static NbuProblem notFound(String code) { return new NbuProblem(Kind.NOT_FOUND, code, null); }
    public static NbuProblem unavailable(Throwable cause) { return new NbuProblem(Kind.UNAVAILABLE, "NBU_UNAVAILABLE", cause); }
    /** The source answered, but with data that must not be used. */
    public static NbuProblem rejected(String code) { return new NbuProblem(Kind.REJECTED, code, null); }
}
