#!/usr/bin/env bash
# A release can publish its guides before Maven Central serves its CLI dependencies.
set -euo pipefail

docs_tag=
cli_tag=
tags=$(git tag --list 'v*' --sort=-v:refname)
for tag in $tags; do
  [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || continue
  version=${tag#v}
  # Check the group that holds the library for this release, including historical tags.
  case "$version" in
    1.[01].*|1.2.0) group_path=io/github/tmp-it-play ;;
    1.2.*|1.3.*|1.4.0) group_path=io/github/vaxcer ;;
    *) group_path=org/vaxcer ;;
  esac
  pom="https://repo.maven.apache.org/maven2/$group_path/vaxcer/$version/vaxcer-$version.pom"
  status=$(curl --silent --show-error --location --head --retry 3 --output /dev/null --write-out '%{http_code}' "$pom")
  case "$status" in
    200)
      docs_tag=${docs_tag:-$tag}
      if git cat-file -e "${tag}:vaxcer-cli/build.gradle.kts" 2>/dev/null; then
        cli_tag=$tag
      fi
      break
      ;;
    404) ;;
    *) echo "::error::Maven Central returned HTTP $status for $pom"; exit 1 ;;
  esac

  [[ -z "$docs_tag" ]] || continue
  sha=$(git rev-list -1 "$tag")
  if [[ "$tag" == "${UPLOADED_TAG:-}" && "$sha" == "$GITHUB_SHA" ]]; then
    docs_tag=$tag
    continue
  fi

  # A subsequent main build must keep the guides CD promoted for this exact tag and commit.
  runs=$(gh api --paginate --method GET "repos/$GITHUB_REPOSITORY/actions/workflows/cd.yml/runs" \
    -f event=push -f branch="$tag" -f head_sha="$sha" --jq '.workflow_runs[].id')
  for run in $runs; do
    published=$(gh api --paginate "repos/$GITHUB_REPOSITORY/actions/runs/$run/jobs?filter=all&per_page=100" \
      --jq '.jobs[] | select(.name == "publish" and .conclusion == "success") | .id')
    if [[ -n "$published" ]]; then
      docs_tag=$tag
      break
    fi
  done
done

if [[ -z "$docs_tag" ]]; then
  echo "::error::No released documentation tag was found."
  exit 1
fi
echo "docs_tag=$docs_tag" >> "$GITHUB_OUTPUT"
echo "cli_tag=$cli_tag" >> "$GITHUB_OUTPUT"
