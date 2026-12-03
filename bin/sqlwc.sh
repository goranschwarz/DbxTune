#! /bin/bash
#=======================================================================
# DbxTune SqlCommandLine (sqlwc) - headless command-line SQL client
#-----------------------------------------------------------------------
scriptPath="$( cd -P "$( dirname "${BASH_SOURCE[0]}" )" && pwd )"

exec "${scriptPath}/dbxtune.sh" sqlwc "$@"
