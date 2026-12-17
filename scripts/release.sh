#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR=$( cd -- "$( dirname -- "${BASH_SOURCE[0]}" )" &> /dev/null && pwd )
PROJECT_ROOT=$( dirname "${SCRIPT_DIR}" )

usage() {
  local USAGE
  USAGE="
Usage: $(basename "${0}") [options] <cli|webui|openvsx> <version>

This scripts starts the release process for different components developed in this repository.
Depending on the selected component, the repository will be tagged which triggers a workflow
to build and publish the respective component.

Options:

  -h             show this help
"
  echo "$USAGE"
  exit 1
}


while getopts "h:" o; do
    case "${o}" in
        *)
            usage
            ;;
    esac
done

COMPONENT=${*:$OPTIND:1}
VERSION=${*:$OPTIND+1:1}

if [ -z "${COMPONENT-}" ] || [ -z "${VERSION-}" ]; then
    usage
fi

COMPONENTS=("cli" "webui" "openvsx")

if ! [[ "${COMPONENTS[*]}" =~ ${COMPONENT} ]]; then
    echo "Component '${COMPONENT}' is not known."
    exit 1
fi

# gh opens the pull request for the next development cycle; checked before anything else, as a
# failure after the tag is pushed leaves a rerun stopping at the existing tag.
command -v gh > /dev/null || { echo "gh (https://cli.github.com) is required but was not found."; exit 1; }
gh auth status > /dev/null 2>&1 || { echo "gh is not logged in; run 'gh auth login' first."; exit 1; }

case "${COMPONENT}" in
    "cli")
        CHANGELOG="cli/CHANGELOG.md"
        PROJECT_VERSION=$(jq -r .version cli/package.json)
        if [[ "${VERSION}" != "${PROJECT_VERSION}" ]]; then
          echo "cli version '${PROJECT_VERSION}' does not match version from tag '${VERSION}'."
          exit 1
        fi
        ;;

    "webui")
        CHANGELOG="webui/CHANGELOG.md"
        PROJECT_VERSION=$(jq -r .version webui/package.json)
        if [[ "${VERSION}" != "${PROJECT_VERSION}" ]]; then
          echo "webui version '${PROJECT_VERSION}' does not match version from tag '${VERSION}'."
          exit 1
        fi
        ;;

    "openvsx")
        CHANGELOG="server/CHANGELOG.md"
        # TODO: the server component currently does not have a version indicator in the build.gradle
        if ! ./server/scripts/dependency-override-check.sh; then
          echo "openvsx server has dependency overrides behind the Spring Boot BOM; review them first."
          exit 1
        fi
        UNRELEASED=$(awk '/^\| Property / { property = $4 } /^\| Compatibility +\| Unreleased/ { print "  " property }' doc/configuration.md)
        if [ -n "${UNRELEASED}" ]; then
          echo "doc/configuration.md still marks these properties as Unreleased; date them to ${VERSION} first:"
          echo "${UNRELEASED}"
          exit 1
        fi
        ;;
esac

# The newest changelog entry must be this release, not the "[next]" placeholder.
LATEST_ENTRY=$(grep -m1 -E '^#{2,3} \[' "${PROJECT_ROOT}/${CHANGELOG}" || true)
if [[ -z "${LATEST_ENTRY}" || "${LATEST_ENTRY}" == *"[next]"* ]]; then
  echo "${CHANGELOG}: latest entry is '${LATEST_ENTRY:-missing}'; replace [next] with the release version and date first."
  exit 1
fi

echo "Releasing component ${COMPONENT}@${VERSION}..."

echo "Checking for uncommitted changes..."
git -C "${PROJECT_ROOT}" status -s -uno | grep '.' && exit 1

if [[ ${COMPONENT} = "openvsx" ]]; then
    TAG="v${VERSION}"
else
    TAG="${COMPONENT}-${VERSION}"
fi

BRANCH=$(git -C "${PROJECT_ROOT}" symbolic-ref --short -q HEAD) || { echo "Not on a branch; check out main or a maintenance branch."; exit 1; }
if git -C "${PROJECT_ROOT}" rev-parse -q --verify "refs/tags/${TAG}" > /dev/null; then
    echo "Tag '${TAG}' already exists."
    exit 1
fi

# A release candidate does not end the development cycle.
NEXT=""
if [[ "${VERSION}" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
    # main moves on to the next minor version, a maintenance branch such as 1.3.x to the next patch.
    if [[ "${BRANCH}" == "main" ]]; then
        NEXT="${BASH_REMATCH[1]}.$((BASH_REMATCH[2] + 1)).0"
    else
        NEXT="${BASH_REMATCH[1]}.${BASH_REMATCH[2]}.$((BASH_REMATCH[3] + 1))"
    fi

    # The next cycle is opened by a pull request, so releasing needs no push access to the branch.
    PR_BRANCH="release/open-${COMPONENT}-${NEXT}"
    if git -C "${PROJECT_ROOT}" rev-parse -q --verify "refs/heads/${PR_BRANCH}" > /dev/null \
        || git -C "${PROJECT_ROOT}" ls-remote --exit-code --heads origin "${PR_BRANCH}" > /dev/null; then
        echo "Branch '${PR_BRANCH}' already exists; delete it first."
        exit 1
    fi

    echo "Preparing the ${COMPONENT} ${NEXT} development cycle..."
    perl -0pi -e 's/^## \[/## [next] (unreleased)\n\n## [/m' "${PROJECT_ROOT}/${CHANGELOG}"
    case "${COMPONENT}" in
        "cli"|"webui")
            DEV_FILE="${COMPONENT}/package.json"
            DEV_VERSION="\"version\": \"${NEXT}-dev.0\""
            perl -0pi -e "s/\"version\": \"\\Q${VERSION}\\E\"/\"version\": \"${NEXT}-dev.0\"/" "${PROJECT_ROOT}/${DEV_FILE}"
            ;;
        "openvsx")
            DEV_FILE="server/src/dev/resources/application.yml"
            DEV_VERSION="version: 'v${NEXT}-dev'"
            perl -0pi -e "s/^(  registry:\\n    version: )'[^']*'/\${1}'v${NEXT}-dev'/m" "${PROJECT_ROOT}/${DEV_FILE}"
            ;;
    esac
    # The file may already hold this version, e.g. after a patch release from main.
    if ! grep -qF "${DEV_VERSION}" "${PROJECT_ROOT}/${DEV_FILE}"; then
        git -C "${PROJECT_ROOT}" checkout -q -- "${CHANGELOG}" "${DEV_FILE}"
        echo "${DEV_FILE}: could not set the development version ${NEXT}; nothing was tagged."
        exit 1
    fi
fi

echo "Tagging repository with '${TAG}'..."
git -C "${PROJECT_ROOT}" tag "${TAG}"

echo "Pushing '${TAG}' to origin..."
# Undo the local changes on a rejected push, e.g. a tag that exists on origin only, so a rerun works.
if ! git -C "${PROJECT_ROOT}" push origin "refs/tags/${TAG}"; then
    git -C "${PROJECT_ROOT}" tag -d "${TAG}" > /dev/null
    if [ -n "${NEXT}" ]; then
        git -C "${PROJECT_ROOT}" checkout -q -- "${CHANGELOG}" "${DEV_FILE}"
    fi
    echo "Pushing '${TAG}' failed; the local tag and changes were removed."
    exit 1
fi

if [ -n "${NEXT}" ]; then
    TITLE="chore: open the ${COMPONENT} ${NEXT} development cycle"
    echo "Opening a pull request for the ${COMPONENT} ${NEXT} development cycle..."
    git -C "${PROJECT_ROOT}" switch -q -c "${PR_BRANCH}"
    git -C "${PROJECT_ROOT}" commit -q -m "${TITLE}" -- "${CHANGELOG}" "${DEV_FILE}"
    git -C "${PROJECT_ROOT}" switch -q "${BRANCH}"
    git -C "${PROJECT_ROOT}" push -q origin "refs/heads/${PR_BRANCH}"
    (cd "${PROJECT_ROOT}" && gh pr create --base "${BRANCH}" --head "${PR_BRANCH}" --title "${TITLE}" \
        --body "Opens the next development cycle after ${TAG}: an empty \`[next]\` section in \`${CHANGELOG}\` and the development version in \`${DEV_FILE}\`.")
fi

echo "Done."
