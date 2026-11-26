#! /bin/bash
#=======================================================================
# dbxConfUpdate - Upgrade or create DbxTune / DbxCentral config files
# Examples:
#   dbxConfUpdate.sh --check-all
#   dbxConfUpdate.sh --upgrade ~/.dbxtune/dbxc/conf/ase.GENERIC.conf
#   dbxConfUpdate.sh -c ~/.dbxtune/dbxc/conf/ase.GENERIC.conf -t ase.GENERIC.SMALL.conf -o ~/.dbxtune/dbxc/conf/ase.SMALL.conf
#-----------------------------------------------------------------------
scriptPath="$( cd -P "$( dirname "${BASH_SOURCE[0]}" )" && pwd )"

${scriptPath}/dbxtune.sh dbxConfUpdate "$@"
