package de.ukon.liger.webservice.rest.dtos;

/** /health's answer. */
public class LigerHealth {

    /** "ok": LiGER answered. */
    public String status = "ok";
    /** Whether the XLE program is there; null when LiGER cannot tell (Windows). */
    public Boolean xle;
    /** Why XLE cannot be used, when {@link #xle} is false. */
    public String message;
    /** The loaded XLE grammar's path as /use_stored_grammar or /change_grammar named it, which
     *  for a store grammar holds its store and revision; null when none is loaded. */
    public String grammar;
    /** Why no grammar is loaded, or what to know about the loaded one. */
    public String grammarMessage;

    public LigerHealth() {
    }

    public LigerHealth(Boolean xle, String message) {
        this.xle = xle;
        this.message = message;
    }
}
