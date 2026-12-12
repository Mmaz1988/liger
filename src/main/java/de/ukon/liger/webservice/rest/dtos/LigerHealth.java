package de.ukon.liger.webservice.rest.dtos;

/** /health's answer. */
public class LigerHealth {

    /** "ok": LiGER answered. */
    public String status = "ok";
    /** Whether the XLE program is there; null when LiGER cannot tell (Windows). */
    public Boolean xle;
    /** Why XLE cannot be used, when {@link #xle} is false. */
    public String message;

    public LigerHealth() {
    }

    public LigerHealth(Boolean xle, String message) {
        this.xle = xle;
        this.message = message;
    }
}
