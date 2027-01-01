import { describe, expect, it } from "vitest";
import { extractScrumIssueKeyFromHash, resolveInitialShellContext } from "../lib/routeResolver";

describe("routeResolver", () => {
  it("opens Media Hub in music mode on music.* and media.* subdomains", () => {
    expect(resolveInitialShellContext({ hostname: "music.example.test", pathname: "/", search: "" })).toEqual({
      initialRoute: "media",
      initialMediaTab: "discover",
      mode: "music",
    });
    expect(resolveInitialShellContext({ hostname: "media.example.test", pathname: "/", search: "?tab=radio" })).toEqual({
      initialRoute: "media",
      initialMediaTab: "radio",
      mode: "music",
    });
  });

  it("supports /media path and ?mode=music query without breaking HA Ingress paths", () => {
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/media", search: "" }).mode).toBe("music");
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/api/hassio_ingress/abc123/media", search: "" }).mode).toBe("music");
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/", search: "?mode=music&tab=library" })).toEqual({
      initialRoute: "media",
      initialMediaTab: "library",
      mode: "music",
    });
  });

  it("defaults to Editorial Hub Home on standard hosts and ingress roots", () => {
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/", search: "" })).toEqual({
      initialRoute: "home",
      initialMediaTab: "discover",
      mode: "hub",
    });
    expect(resolveInitialShellContext({ hostname: "ha.example.test", pathname: "/api/hassio_ingress/abc123/", search: "" }).initialRoute).toBe("home");
  });

  it("parses #plugins?plugin=<slug> and web+smarthome:// protocol links", () => {
    const pluginCtx = resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/", search: "", hash: "#plugins?plugin=homeassistant" });
    expect(pluginCtx.initialRoute).toBe("plugins");
    expect(pluginCtx.initialPluginSlug).toBe("homeassistant");

    const protoCtx = resolveInitialShellContext({
      hostname: "hub.example.test",
      pathname: "/",
      search: "",
      hash: "#link=web%2Bsmarthome%3A%2F%2Fstore%2Fplugin%2Fmedia-hub",
    });
    expect(protoCtx.initialRoute).toBe("plugins");
    expect(protoCtx.initialPluginSlug).toBe("media-hub");

    const surfaceProto = resolveInitialShellContext({
      hostname: "hub.example.test",
      pathname: "/",
      search: "",
      hash: "#link=web%2Bsmarthome%3A%2F%2Fsmarthome",
    });
    expect(surfaceProto.initialRoute).toBe("smarthome");

    const installHash = resolveInitialShellContext({
      hostname: "hub.example.test",
      pathname: "/",
      search: "",
      hash: "#plugins?install_repo=https%3A%2F%2Fgithub.com%2Fexample%2Fmy-plugin",
    });
    expect(installHash.initialRoute).toBe("plugins");
    expect(installHash.initialInstallRepoUrl).toBe("https://github.com/example/my-plugin");

    const installProto = resolveInitialShellContext({
      hostname: "hub.example.test",
      pathname: "/",
      search: "",
      hash: "#link=web%2Bsmarthome%3A%2F%2Fstore%2Finstall-repo%3Furl%3Dhttps%253A%252F%252Fgithub.com%252Fexample%252Fmy-plugin",
    });
    expect(installProto.initialRoute).toBe("plugins");
    expect(installProto.initialInstallRepoUrl).toBe("https://github.com/example/my-plugin");
  });

  it("decodes valid #/scrum/<key> hashes and rejects invalid or malformed keys", () => {
    expect(extractScrumIssueKeyFromHash("#/scrum/CEV-42")).toBe("CEV-42");
    expect(extractScrumIssueKeyFromHash("#/scrum/CEV-42/")).toBe("CEV-42");
    expect(extractScrumIssueKeyFromHash("#scrum/CEV_99?foo=bar")).toBe("CEV_99");
    expect(extractScrumIssueKeyFromHash("#/scrum/CEV%2D42")).toBe("CEV-42");
    expect(extractScrumIssueKeyFromHash("#/scrum/%E0%A4%A")).toBeNull();
    expect(extractScrumIssueKeyFromHash("#/scrum/bad/extra")).toBeNull();
    expect(extractScrumIssueKeyFromHash("#/scrum/../secret")).toBeNull();
    expect(extractScrumIssueKeyFromHash("#/media")).toBeNull();
  });
});
