package com.banshpallabs.ekant;

/** Product name and contact points, in one place for easy rebranding. */
public final class Brand {
    private Brand() {}

    /** Short name used inside the app. Play Store title: "Ekant: Offline AI Chat & Docs". */
    public static final String NAME = "Ekant";

    /** Where "Report response" sends user reports. Banshpal Labs support address. */
    public static final String SUPPORT_EMAIL = "contact@banshpallabs.com";

    /** Ekant's privacy policy on the Banshpal Labs site (docs/site/privacy/ekant/index.html in this repo). */
    public static final String PRIVACY_URL = "https://banshpallabs.com/privacy/ekant/";

    /** Fallback for reports when no e-mail is set: GitHub issues of the project. */
    public static final String ISSUES_URL = "https://github.com/banshpalharsh/Ekant/issues/new";

    /** Always-on safety rules, prepended to every system prompt (Google Play AI-generated content policy). */
    public static final String SAFETY_RULES =
            "Be helpful and honest. Decline requests that are illegal, dangerous, hateful, sexually explicit, "
                    + "or that sexualize minors, and briefly say why.";
}
