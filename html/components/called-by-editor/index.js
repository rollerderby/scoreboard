const DEFAULT_CALLED_BY_POSITIONS = ["IPRF", "IPRR", "JR1", "JR2", "OPRF", "OPRM", "OPRR", "PLT1", "PLT2", "PBM"];

(function () {
  const gameId = _windowFunctions.getParam('game');
  if (!gameId) {
    return;
  }
  const prefix = 'ScoreBoard.Game(' + gameId + ').';
  WS.Register([prefix + 'Ref(*).P1Team', prefix + 'Ref(*).Swap', prefix + 'OfficialPosition(*).Team']);
})();

function cbeToggleReassign(k, v, elem) {
  // toggles the ability to edit the officials assigned to the positions of the default positions
  elem.closest('.CalledBy').toggleClass('Reassign');
  elem.toggleClass('sbActive', elem.closest('.CalledBy').hasClass('Reassign'));
}

function _assignCaller(penaltyStatePath, callingPosition, callingOfficial) {
  WS.Set(penaltyStatePath + '.CallingPosition', callingPosition);
  WS.Set(penaltyStatePath + '.CallingOfficial', callingOfficial);
}

function _getPositionShortNameFromPositionID(officialPositionID) {
  // extracts the short name (such as IPRR) from the officialPositionID
  return officialPositionID ? officialPositionID.split('_').pop() : '';
}

function _getOfficialIDFromOfficialPositionShortName(k, positionShortName) {
  // looks up the ID of the Official currently assigned to the OfficialPosition
  return WS.state[k.upTo('Game') + '.OfficialPosition(' + positionShortName + ').CurrentOfficial'] || null;
}

function _getOfficialType (k, officialId) {
  // finds which collection, Ref or Nso, the Official is stored in
  return officialId ? (WS.state[k.upTo('Game') + '.Nso(' + officialId + ').Name'] !== undefined ? 'Nso' : 'Ref') : null;
}

function _getOfficialStatePath(k, officialId) {
  // finds the state path to the stored Official
  return officialId ? (k.upTo('Game') + '.' + _getOfficialType(k, officialId) + '(' + officialId + ')') : null;
}

function _callingOfficialIsAssignedToCallingPosition (k, penaltyStatePath) {
  const callingPositionID = WS.state[penaltyStatePath + '.CallingPosition']
  const callingOfficialID = WS.state[penaltyStatePath + '.CallingOfficial']
  const callingPositionShortName = _getPositionShortNameFromPositionID(callingPositionID)
  const officialAssignedToPositionID = _getOfficialIDFromOfficialPositionShortName(k, callingPositionShortName) || null
  return Boolean(callingPositionID) && officialAssignedToPositionID == callingOfficialID
}

function _closeDialogOnCallerSelection(k, v, elem, event) {
  // Ignore clicks inside .OnEdit (propagated from position editing controls) and keep the current value
  if (event && $(event.target).closest('.OnEdit').length) {
    return;
  }

  // close the dialog on caller selection, if the penalty code has also been assigned
  const penaltyStatePath = _getPenaltyStatePath(elem);
  if (WS.state[penaltyStatePath + '.Code']) {
    sbCloseDialog(k, v, elem, event);
  }
}

function cbeGetCallingPositionName(k) {
  return WS.state[k.upTo('Game') + '.OfficialPosition(' + _getPositionShortNameFromPositionID(WS.state[k.upTo('Penalty') + '.CallingPosition']) + ').Name']
}

function cbeGetCallingOfficialName(k) {
  const callingOfficialID = WS.state[k.upTo('Penalty') + '.CallingOfficial']
  return WS.state[k.upTo('Game') + '.' + _getOfficialType(k, callingOfficialID) + '(' + callingOfficialID + ').Name']
}

function cbeToCalledByDisplay(k) {
  // generates the Position: Name label for the read-only "Called By" field
  const callingPositionName = cbeGetCallingPositionName(k)
  const callingOfficialName = cbeGetCallingOfficialName(k)

  if (callingPositionName && callingOfficialName) {
    return callingPositionName + ' : ' + callingOfficialName;
  }
  return callingPositionName || callingOfficialName || '';
}

function _getRole(shortName) {
  // transforms the OfficialPosition short name back to the Official role name
  if (shortName == 'IPRR') {
    return "Head Referee"
  }
  if (shortName == 'IPRF') {
    return "Inside Pack Referee"
  }

  if (shortName.startsWith("JR")) {
    return "Jammer Referee"
  }

  if (shortName.startsWith("OPR")) {
    return "Outside Pack Referee"
  }

  if (shortName.startsWith("PLT")) {
    return "Penalty Lineup Tracker"
  }

  return "Penalty Box Manager"
}

//###################################################################
// Default OfficialPositions 
//###################################################################
function cbeIsDefaultOfficialPositionActive (k, v, elem) {
  // Default section is active when:
  //  the CallingPosition is one of the default positions, and  
  //  the CallingOfficial matches the CallingPosition.CurrentOfficial
  const penaltyStatePath = _getPenaltyStatePath(elem);

  const divPositionShortName = elem.attr('OfficialPosition');
  const divPositionID = elem.attr('data-position-id');
  const divPositionIsDefaultPosition = DEFAULT_CALLED_BY_POSITIONS.includes(divPositionShortName)
  
  const divIDMatchesCallingPositionID = divPositionID == WS.state[penaltyStatePath + '.CallingPosition']

  return divPositionIsDefaultPosition && divIDMatchesCallingPositionID && _callingOfficialIsAssignedToCallingPosition(k, penaltyStatePath)
}

function cbeToggleDefaultOfficialPosition(k, v, elem, event) {
  // Handles a click in a default position
  // When the div has class sbActive, it clears the assignment.
  // Otherwise, it sets the assignment.

  if (event && $(event.target).closest('.OnEdit').length) {
    // Ignore clicks inside .OnEdit (propagated from position editing controls)
    return;
  }

  const penaltyStatePath = _getPenaltyStatePath(elem);
  
  if (elem.hasClass('sbActive')) {
    _assignCaller(penaltyStatePath, null, null);
  } else {
    const positionShortName = elem.attr('OfficialPosition');
    const callingPositionID = elem.attr('data-position-id');
    const callingOfficialID = _getOfficialIDFromOfficialPositionShortName(k, positionShortName);
    _assignCaller(penaltyStatePath, callingPositionID, callingOfficialID);
  }

  _closeDialogOnCallerSelection(k, v, elem, event);
}

function cbeReassignPosition (k, incomingOfficialId, elem) {
  const officialPositionElem = elem.closest('.OfficialPosition')
  const positionId = officialPositionElem.attr('data-position-id')
  const positionShortName = officialPositionElem.attr('OfficialPosition');
  const currentOfficialId = _getOfficialIDFromOfficialPositionShortName(k, positionShortName);

  var swap = positionShortName.startsWith("JR")

  var teamId = WS.state[k.upTo('Game') + '.OfficialPosition(' + positionShortName + ').Team']
  if (teamId && swap && WS.state[k.upTo('Game') + '.CurrentPeriodNumber'] == 2) {
    teamId = teamId.slice(0, -1) + (teamId.endsWith('_1') ? '2' : '1')
  }

  if (currentOfficialId != null) {
    const currentOfficialStatePath = _getOfficialStatePath(k, currentOfficialId)

    swap = WS.state[currentOfficialStatePath + ".Swap"]
    teamId = WS.state[currentOfficialStatePath + ".P1Team"]

    WS.Set(currentOfficialStatePath + ".Role", "")
  }
  
  if (incomingOfficialId) {
    const incomingOfficialStatePath = _getOfficialStatePath(k, incomingOfficialId)
    WS.Set(incomingOfficialStatePath + ".Role", _getRole(positionShortName))
    WS.Set(incomingOfficialStatePath + ".P1Team", teamId)
    WS.Set(incomingOfficialStatePath + ".Swap", swap)
    WS.Set(incomingOfficialStatePath + ".CurrentPosition", positionId)
  }
}

function cbeIsOfficialAssignedToDefaultPosition(k, v, elem) {
  return elem.attr('value') == _getOfficialIDFromOfficialPositionShortName(k, elem.closest('.OfficialPosition').attr('OfficialPosition'))
}

//###################################################################
// Other OfficialPositions 
//###################################################################
function cbeIsOtherOfficialPositionActive (k, v, elem) {
  // Other section is active when:
  //  the CallingPosition is not one of the default positions, and 
  //  the CallingOfficial matches the CallingPosition.CurrentOfficial
  const penaltyStatePath = _getPenaltyStatePath(elem);
  const callingPositionIsDefaultPosition = DEFAULT_CALLED_BY_POSITIONS.includes(_getPositionShortNameFromPositionID(WS.state[penaltyStatePath + '.CallingPosition']))
  return !callingPositionIsDefaultPosition && _callingOfficialIsAssignedToCallingPosition(k, penaltyStatePath)
}

function cbeGetOtherOfficialPositionOptionText(k) {
  // generates the Position: Official labels for the 'Other' select control
  const positionStatePath = k.upTo('OfficialPosition')
  const positionName = WS.state[positionStatePath + '.Name'];
  const currentOfficialName = WS.state[positionStatePath + '.CurrentOfficialName'];
  if (positionName && currentOfficialName) {
    return positionName + ': ' + currentOfficialName;
  }
  return positionName || currentOfficialName || '';
}

function cbeIsOtherOfficialPositionOptionSelectedInitialValue(k, v, elem) {
  // option is selected when:
  //  it's value matches the CallingPosition, and
  //  the CallingOfficial matches the CallingPosition.CurrentOfficial
  const penaltyStatePath = _getPenaltyStatePath(elem);
  return (elem.attr('value') == WS.state[penaltyStatePath + '.CallingPosition']) && _callingOfficialIsAssignedToCallingPosition(k, penaltyStatePath)
}

function cbeSelectOtherOfficialPosition(k, callingPositionID, elem, event) {
  // handles a selection change in the Other input
  // an empty selection clears the assignment
  // a non-empty selection sets the assignment
  const penaltyStatePath = _getPenaltyStatePath(elem);

  if (!callingPositionID) {
    _assignCaller(penaltyStatePath, null, null)
  } else {
    const positionShortName = _getPositionShortNameFromPositionID(callingPositionID) 
    const callingOfficialID = _getOfficialIDFromOfficialPositionShortName(k, positionShortName)
    _assignCaller(penaltyStatePath, callingPositionID, callingOfficialID)
  }

  _closeDialogOnCallerSelection(k, callingPositionID, elem, event);
}

function cbeClearOtherOfficialPosition(k, v, elem, event) {
  // Handles a click in the Other section
  //  When the div has class sbActive, it clears the assignment.
  //  Otherwise, the click is ignored

  // Ignore clicks on the select controls inside this div
  if (event && $(event.target).closest('select').length) {
    return;
  }

  if (elem.hasClass('sbActive')) {
    _assignCaller(_getPenaltyStatePath(elem), null, null);
    _closeDialogOnCallerSelection(k, v, elem, event);
  }
}

//###################################################################
// Temporary OfficialPosition + Official Assignment
//###################################################################
function cbeIsTemporaryAssignmentActive (k, v, elem) {
  // Temporary Assignment section is active when:
  //  a CallingPosition or CallingOfficial is assigned, and
  //  the CallingOfficial does not match CallingPosition.CurrentOfficial
  const penaltyStatePath = _getPenaltyStatePath(elem);
  const callingPositionID = WS.state[penaltyStatePath + '.CallingPosition'] || ""
  const callingOfficialID = WS.state[penaltyStatePath + '.CallingOfficial'] || ""
  return (callingPositionID || callingOfficialID) ? !_callingOfficialIsAssignedToCallingPosition(k, penaltyStatePath) : false
}

function cbeToggleTemporaryAssignment(k, v, elem, event) {
  // Handles a click in the Temporary Assignment section.
  // When the div has class sbActive, it clears the assignment.
  // Otherwise, it assigns the OfficialPosition + Official currently selected in the drop downs

  // Ignore clicks on the select controls inside this div
  if (event && $(event.target).closest('select').length) {
    return;
  }
  
  const penaltyStatePath = _getPenaltyStatePath(elem);
  
  if (elem.hasClass('sbActive')) {
    _assignCaller(penaltyStatePath, null, null);
  } else {
    const selects = elem.find('select')
  
    const selectedCallingPositionID = selects.eq(0).val();
    const selectedCallingOfficialID = selects.eq(1).val();

    _assignCaller(penaltyStatePath, selectedCallingPositionID, selectedCallingOfficialID);
  }

  _closeDialogOnCallerSelection(k, v, elem, event);
}