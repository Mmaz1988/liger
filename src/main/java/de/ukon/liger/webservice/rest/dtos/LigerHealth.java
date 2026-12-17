package de.ukon.liger.webservice.rest.dtos;

import java.util.LinkedHashMap;
import java.util.Map;

/** /health's answer: the shape every XLE+Glue service uses (status, version, needs, message; see
 *  xleplusglue Redis/service_info.py), and what LiGER has loaded. */
public class LigerHealth {

    /** "ok", or "incomplete" when something in {@link #needs} was not found. */
    public String status = "ok";
    public String version;
    /** What LiGER needs on this machine, and whether it was found; without xle when it cannot tell. */
    public Map<String, Boolean> needs = new LinkedHashMap<>();
    /** Whether the XLE program is there; null when LiGER cannot tell (Windows). */
    public Boolean xle;
    /** What is missing, and what to do about it; why XLE cannot be used when {@link #xle} is false. */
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
