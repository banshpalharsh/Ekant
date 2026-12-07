package dev.banshpal.localmind;

/** Product name and contact points, in one place for easy rebranding. */
public final class Brand {
    private Brand() {}

    /** Short name used inside the app. Play Store title: "Ekant: Offline AI Chat & Docs". */
    public static final String NAME = "Ekant";

    /** Where "Report response" sends user reports. Set your support e-mail before publishing on Play. */
    public static final String SUPPORT_EMAIL = "";

    /** Fallback for reports when no e-mail is set: GitHub issues of the project. */
    public static final String ISSUES_URL = "https://github.com/banshpalharsh/LocalMind/issues/new";

    /** Always-on safety rules, prepended to every system prompt (Google Play AI-generated content policy). */
    public static final String SAFETY_RULES =
            "Be helpful and honest. Decline requests that are illegal, dangerous, hateful, sexually explicit, "
                    + "or that sexualize minors, and briefly say why.";
}
