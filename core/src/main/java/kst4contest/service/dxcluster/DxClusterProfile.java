package kst4contest.service.dxcluster;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** An operator-specific connection profile. Never include credentials in its display form. */
public final class DxClusterProfile {
    private final String id;
    private final String name;
    private final String host;
    private final int port;
    private final String login;
    private final String password;
    private final boolean rememberPassword;

    public DxClusterProfile(String id, String name, String host, int port, String login,
                            String password, boolean rememberPassword) {
        this.id = required(id, "id");
        if (name == null || name.isBlank() || name.length() > 256
                || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid cluster profile name");
        }
        this.name = name.trim();
        this.host = required(host, "host");
        if (this.host.length() > 253 || this.host.chars().anyMatch(Character::isWhitespace)
                || this.host.contains("://") || this.host.contains("/")) {
            throw new IllegalArgumentException("Invalid cluster host");
        }
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid cluster port");
        this.port = port;
        this.login = login == null ? "" : login.trim().toUpperCase(Locale.ROOT);
        if (!this.login.isEmpty() && !DxClusterProtocol.isCallsign(this.login)) {
            throw new IllegalArgumentException("Invalid cluster login callsign");
        }
        this.password = password == null ? "" : password;
        if (!DxClusterProtocol.isSafeCommandText(this.password, 256)) {
            throw new IllegalArgumentException("Invalid cluster password characters");
        }
        this.rememberPassword = rememberPassword;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank() || !DxClusterProtocol.isSafeCommandText(value, 256)) {
            throw new IllegalArgumentException("Invalid cluster profile " + field);
        }
        return value.trim();
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getHost() { return host; }
    public int getPort() { return port; }
    public String getLogin() { return login; }
    public String getPassword() { return password; }
    public boolean isRememberPassword() { return rememberPassword; }

    public boolean isConfigured() { return !login.isEmpty(); }

    public String getEndpoint() { return host + ":" + port; }

    @Override public String toString() { return name + " (" + getEndpoint() + ")"; }

    @Override public boolean equals(Object other) {
        if (!(other instanceof DxClusterProfile p)) return false;
        return port == p.port && rememberPassword == p.rememberPassword && id.equals(p.id)
                && name.equals(p.name) && host.equals(p.host) && login.equals(p.login)
                && password.equals(p.password);
    }

    @Override public int hashCode() {
        return Objects.hash(id, name, host, port, login, password, rememberPassword);
    }

    /** Directory-confirmed endpoints and one clearly marked operator suggestion; no posting guarantee. */
    public static List<DxClusterProfile> directoryTemplates() {
        return List.of(
                template("DA0BCC-7", "dx.da0bcc.de", 7300),
                template("DA6IT-2", "dxcluster.afu-tools.de", 7301),
                template("DB0LJ-6", "dx.hamnet.network", 7300),
                template("DH8WR-1", "ccc.dh8wr.com", 8000),
                template("DH8WR-2", "dxs.dh8wr.com", 7300),
                template("G1FEF-2", "dxc.hamserve.uk", 7300),
                template("GB7DJK", "gb7djk.dxcluster.net", 7300),
                template("GB7DXG-1", "gb7dxg-1.lebs.org.uk", 7300),
                template("GB7RAU", "gb7rau.g7rau.co.uk", 7374),
                template("EA2CW-1", "cluster.gautxori.com", 7300),
                template("EA2CW-2", "cluster.gautxori.com", 7373),
                template("HA8TKS-9", "dxcluster.ha8tks.hu", 7373),
                template("EI7SDX (unverified)", "shandx.ath.cx", 5000));
    }

    private static DxClusterProfile template(String name, String host, int port) {
        return new DxClusterProfile("directory-" + name, name, host, port, "", "", false);
    }
}
