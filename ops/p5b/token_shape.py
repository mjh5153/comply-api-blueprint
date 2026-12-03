# implements: DEC-IDP (P5b check: token shape)
"""Usage: python3 -I ops/p5b/token_shape.py <config.json> <user>. Records claim names only."""
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402


def main():
    cfg = common.load_config(sys.argv[1])
    token = common.sign_in(cfg, sys.argv[2])
    shape = common.claim_shape(token)
    status, keys, _ = common.http("GET", common.X509)
    shape["kidInX509Map"] = status == 200 and isinstance(keys, dict) and shape["kid"] in keys
    status, me, _ = common.api(cfg, "GET", "/v1/me", token)
    shape["meStatus"] = status
    shape["pass"] = shape_passes(shape)
    print(json_line(shape))
    common.write_result(cfg, "token-shape", shape)


def shape_passes(shape):
    return bool("tenant" in shape["firebase"] and "sign_in_provider" in shape["firebase"]
                and "roles" in shape["claims"] and shape["rolesIsStringArray"] and shape["kidInX509Map"]
                and shape["meStatus"] == 200)


def json_line(shape):
    return " ".join("%s=%s" % (k, shape[k]) for k in sorted(shape))


if __name__ == "__main__":
    main()
