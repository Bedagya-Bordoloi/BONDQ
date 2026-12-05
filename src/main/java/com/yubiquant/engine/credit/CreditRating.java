package com.yubiquant.engine.credit;

/** Standard credit rating scale with ordinal rank (0 = SOV, 1 = AAA, ..., 14 = D). */
public enum CreditRating {
    SOV("SOV", 0),
    AAA("AAA", 1),
    AA_PLUS("AA+", 2),
    AA("AA", 3),
    AA_MINUS("AA-", 4),
    A_PLUS("A+", 5),
    A("A", 6),
    A_MINUS("A-", 7),
    BBB_PLUS("BBB+", 8),
    BBB("BBB", 9),
    BBB_MINUS("BBB-", 10),
    BB("BB", 11),
    B("B", 12),
    C("C", 13),
    D("D", 14),
    UNRATED("UNRATED", 15);

    private final String label;
    private final int rank;

    CreditRating(String label, int rank) {
        this.label = label;
        this.rank = rank;
    }

    public String label() {
        return label;
    }

    public int rank() {
        return rank;
    }

    public boolean isInvestmentGrade() {
        return rank <= BBB_MINUS.rank;
    }

    public static CreditRating fromString(String s) {
        if (s == null || s.isBlank()) return UNRATED;
        String norm = s.trim().toUpperCase();
        for (CreditRating r : values()) {
            if (r.label.equals(norm) || r.name().equals(norm)) {
                return r;
            }
        }
        return UNRATED;
    }

    public static double defaultSpreadBps(CreditRating r) {
        return switch (r) {
            case SOV -> 0.0;
            case AAA -> 55.0;
            case AA_PLUS -> 95.0;
            case AA -> 130.0;
            case AA_MINUS -> 165.0;
            case A_PLUS -> 210.0;
            case A -> 260.0;
            case A_MINUS -> 320.0;
            case BBB_PLUS -> 390.0;
            case BBB -> 460.0;
            case BBB_MINUS -> 550.0;
            case BB -> 780.0;
            case B -> 1150.0;
            case C -> 1800.0;
            case D -> 3500.0;
            case UNRATED -> 500.0;
        };
    }

    public static double defaultRecoveryRate(CreditRating r) {
        return switch (r) {
            case SOV -> 0.65;
            case AAA, AA_PLUS, AA, AA_MINUS -> 0.45;
            case A_PLUS, A, A_MINUS -> 0.40;
            case BBB_PLUS, BBB, BBB_MINUS -> 0.35;
            default -> 0.25;
        };
    }
}
