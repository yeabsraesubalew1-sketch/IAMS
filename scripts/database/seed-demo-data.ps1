param(
    [string]$BaseUrl = "http://127.0.0.1:8080/iams-server",
    [string]$TomcatHome = "",
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0
. (Join-Path $PSScriptRoot "..\_load-setenv.ps1")

function Resolve-OptionalPlain([string]$envName, [string]$prompt) {
    foreach ($scope in @("Process", "User", "Machine")) {
        $val = [Environment]::GetEnvironmentVariable($envName, $scope)
        if (-not [string]::IsNullOrEmpty($val)) { return $val }
    }
    $loaded = Get-IamsSetEnvValues -TomcatHome $TomcatHome
    if ($loaded.Path -and $loaded.Values.ContainsKey($envName.ToUpperInvariant())) {
        $val = $loaded.Values[$envName.ToUpperInvariant()]
        if ($val) {
            Write-Host "Using $envName from '$($loaded.Path)'." -ForegroundColor DarkGray
            return $val
        }
    }
    return Read-Host $prompt
}

function Invoke-Api($sess, [string]$method, [string]$path, $body = $null) {
    $uri = "$BaseUrl$path"
    try {
        if ($null -ne $body) {
            $json = $body | ConvertTo-Json -Depth 10
            return Invoke-RestMethod -Method $method -Uri $uri -WebSession $sess -ContentType "application/json" -Body $json
        }
        return Invoke-RestMethod -Method $method -Uri $uri -WebSession $sess
    }
    catch {
        $detail = ""
        if ($_.ErrorDetails -and $_.ErrorDetails.Message) {
            $detail = $_.ErrorDetails.Message
        }
        elseif ($_.Exception.Response) {
            try {
                $stream = $_.Exception.Response.GetResponseStream()
                if ($stream) {
                    $reader = New-Object System.IO.StreamReader($stream)
                    $detail = $reader.ReadToEnd()
                    $reader.Close()
                }
            } catch { }
        }
        if ($detail) {
            throw "$method $path failed: $($_.Exception.Message) -> $detail"
        }
        throw "$method $path failed: $($_.Exception.Message)"
    }
}

function Login-Session([string]$user, [string]$pass) {
    $s = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    Invoke-Api $s "POST" "/api/v1/auth/login" @{ identifier = $user; password = $pass } | Out-Null
    return $s
}

function Try-Create([scriptblock]$action, [string]$label) {
    try {
        $res = & $action
        Write-Host "  [OK] $label" -ForegroundColor Green
        return $res
    } catch {
        Write-Host "  [SKIP/WARN] $label : $($_.Exception.Message)" -ForegroundColor Yellow
        return $null
    }
}

Write-Host "=== IAMS Demo Data Seeder ===" -ForegroundColor Cyan
try {
Write-Host "Target backend: $BaseUrl" -ForegroundColor DarkGray
$adminUser = Resolve-OptionalPlain "IAMS_ADMIN_USERNAME" "Institutional Administrator username"
$adminPass = Resolve-IamsSecretValue -EnvVarName "IAMS_ADMIN_PASSWORD" -Prompt "Institutional Administrator password" -TomcatHome $TomcatHome
$demoPass  = Resolve-IamsSecretValue -EnvVarName "IAMS_DEMO_PASSWORD"  -Prompt "Password to assign to demo accounts (min 12 chars)" -TomcatHome $TomcatHome
if ($demoPass.Length -lt 12) { throw "Demo password must be at least 12 characters." }

$adm = Login-Session $adminUser $adminPass
Write-Host "`n[1/8] Creating departments..." -ForegroundColor Cyan
$allDepts = (Invoke-Api $adm "GET" "/api/v1/departments").departments
function Ensure-Dept([string]$code, [string]$name) {
    $existing = $allDepts | Where-Object { $_.code -eq $code }
    if ($existing) { return $existing }
    return Invoke-Api $adm "POST" "/api/v1/departments" @{ code = $code; name = $name }
}
$dCS  = Ensure-Dept "CS"  "Computer Science"
$dEE  = Ensure-Dept "EE"  "Electrical Engineering"
$dME  = Ensure-Dept "ME"  "Mechanical Engineering"
$dLIB = Ensure-Dept "LIB" "University Library"
Write-Host "  Departments ready: CS(#$($dCS.departmentId)), EE(#$($dEE.departmentId)), ME(#$($dME.departmentId)), LIB(#$($dLIB.departmentId))" -ForegroundColor Green

Write-Host "`n[2/8] Creating nested physical location hierarchy..." -ForegroundColor Cyan
$allLocs = (Invoke-Api $adm "GET" "/api/v1/locations").locations
function Ensure-Loc($parentId, [string]$type, [string]$code, [string]$name, [string]$desc) {
    $existing = $allLocs | Where-Object { $_.code -eq $code }
    if ($existing) { return $existing }
    return Invoke-Api $adm "POST" "/api/v1/locations" @{
        parentLocationId = $parentId
        locationType = $type
        code = $code
        name = $name
        description = $desc
    }
}
$locSite   = Ensure-Loc $null       "SITE"         "MAIN-SITE"  "Main Campus"           "Primary campus site"
$locStore  = Ensure-Loc $locSite.locationId "STORAGE_AREA" "CEN-STORE" "Central Store"  "Institutional central pool warehouse"
$locBlkA   = Ensure-Loc $locSite.locationId "BUILDING"     "BLK-A"     "Engineering Block A" "Academic labs & offices"
$locFlr1   = Ensure-Loc $locBlkA.locationId "FLOOR"        "BLK-A-F1"  "Block A Floor 1" "Ground floor wing"
$locCsLab  = Ensure-Loc $locFlr1.locationId "ROOM"         "CS-LAB101" "CS Lab 101"      "Software engineering lab"
$locEeLab  = Ensure-Loc $locFlr1.locationId "ROOM"         "EE-LAB102" "EE Lab 102"      "Electronics & circuits lab"
$locMeLab  = Ensure-Loc $locFlr1.locationId "ROOM"         "ME-LAB103" "ME Workshop 103" "Mechanical workshop"
$locLibRm  = Ensure-Loc $locBlkA.locationId "ROOM"         "LIB-READ"  "Main Reading Hall" "University library reading room"
Write-Host "  Locations ready (Central Store #$($locStore.locationId), CS Lab #$($locCsLab.locationId), EE Lab #$($locEeLab.locationId))" -ForegroundColor Green

Write-Host "`n[3/8] Creating demo user accounts across all roles..." -ForegroundColor Cyan
$allUsers = (Invoke-Api $adm "GET" "/api/v1/users").users
$wideScope = @{ mode = "INSTITUTION_WIDE"; departmentIds = @(); categoryIds = @() }
function Ensure-User([string]$personId, [string]$uname, [string]$name, $roles, $depts, $scope = $null) {
    $existing = $allUsers | Where-Object { $_.username -eq $uname }
    if ($existing) { return $existing }
    $u = Invoke-Api $adm "POST" "/api/v1/users" @{
        institutionalPersonId = $personId
        username = $uname
        email = "$uname@dbu.edu.et"
        displayName = $name
        password = $demoPass
        affiliations = @("EMPLOYEE")
        roles = $roles
        departmentIds = $depts
        inventoryScope = $scope
    }
    Write-Host "  [OK] $uname ($($roles -join ', '))" -ForegroundColor Green
    return $u
}
$uReqCs   = Ensure-User "DBU-REQ-101" "requester_cs"  "Abel Tadesse"      @("REQUESTER")                                                    @($dCS.departmentId)
$uReqEe   = Ensure-User "DBU-REQ-102" "requester_ee"  "Selamawit Bekele"  @("REQUESTER")                                                    @($dEE.departmentId)
$uSupCs   = Ensure-User "DBU-SUP-101" "sup_cs"        "Hanna Girma"       @("DEPARTMENT_SUPERVISOR")                                        @($dCS.departmentId)
$uSupEe   = Ensure-User "DBU-SUP-102" "sup_ee"        "Dawit Alemu"       @("DEPARTMENT_SUPERVISOR")                                        @($dEE.departmentId)
$uCustCs  = Ensure-User "DBU-CST-101" "cust_cs"       "Meron Kebede"      @("ASSET_CUSTODIAN")                                              @($dCS.departmentId)
$uCustEe  = Ensure-User "DBU-CST-102" "cust_ee"       "Yonas Tesfaye"     @("ASSET_CUSTODIAN")                                              @($dEE.departmentId)
$uMgr     = Ensure-User "DBU-MGR-101" "asset_mgr"     "Samuel Worku"      @("ASSET_MANAGER")                                                @()                  $wideScope
$uTech    = Ensure-User "DBU-TEC-101" "tech_01"       "Biniam Hailu"      @("TECHNICIAN")                                                   @()
$uInsp    = Ensure-User "DBU-INS-101" "inspector_01"  "Rahel Dereje"      @("INSPECTOR")                                                    @()
$uCombo   = Ensure-User "DBU-CMB-101" "combo_user"    "Tigist Assefa"     @("REQUESTER","DEPARTMENT_SUPERVISOR","ASSET_MANAGER")            @($dCS.departmentId) $wideScope

$mgr    = Login-Session "asset_mgr"    $demoPass
$reqCs  = Login-Session "requester_cs" $demoPass
$reqEe  = Login-Session "requester_ee" $demoPass
$supCs  = Login-Session "sup_cs"       $demoPass
$supEe  = Login-Session "sup_ee"       $demoPass
$custCs = Login-Session "cust_cs"      $demoPass
$tech   = Login-Session "tech_01"      $demoPass
$combo  = Login-Session "combo_user"   $demoPass

Write-Host "`n[4/8] Creating asset categories & types..." -ForegroundColor Cyan
$allCats = (Invoke-Api $mgr "GET" "/api/v1/catalogue/categories").categories
function Ensure-Cat([string]$code, [string]$name, [string]$desc) {
    $ex = $allCats | Where-Object { $_.code -eq $code }
    if ($ex) { return $ex }
    return Invoke-Api $mgr "POST" "/api/v1/catalogue/categories" @{ code = $code; name = $name; description = $desc }
}
$cComp = Ensure-Cat "IT-COMP" "Computing Equipment" "Laptops, desktops, workstations"
$cNet  = Ensure-Cat "IT-NET"  "Networking Gear"     "Switches, routers, access points"
$cFurn = Ensure-Cat "FURN"    "Office Furniture"    "Chairs, desks, lab tables"
$cCons = Ensure-Cat "CONS"    "Consumables & Supplies" "Paper, cabling, toner"

$allTypes = (Invoke-Api $mgr "GET" "/api/v1/catalogue/types").assetTypes
function Ensure-Type($catId, [string]$code, [string]$name, [string]$mfg, [string]$model, [string]$mode, [bool]$borrow, [bool]$mandCust) {
    $ex = $allTypes | Where-Object { $_.code -eq $code }
    if ($ex) { return $ex }
    return Invoke-Api $mgr "POST" "/api/v1/catalogue/types" @{
        categoryId = $catId; code = $code; name = $name; manufacturer = $mfg; model = $model
        description = "$name ($mfg $model)"; inventoryMode = $mode; borrowEligible = $borrow; mandatoryCustodian = $mandCust
    }
}
$tLaptop  = Ensure-Type $cComp.categoryId "LT-DELL"  "Dell Latitude 5540"   "Dell"     "Latitude 5540"  "INDIVIDUALLY_TRACKED" $true  $true
$tDesktop = Ensure-Type $cComp.categoryId "DT-HP"    "HP ProDesk 400"       "HP"       "ProDesk 400 G9" "INDIVIDUALLY_TRACKED" $false $true
$tSwitch  = Ensure-Type $cNet.categoryId  "SW-CISCO" "Cisco 24-Port Switch" "Cisco"    "CBS250-24T"     "INDIVIDUALLY_TRACKED" $false $false
$tChair   = Ensure-Type $cFurn.categoryId "CH-ERG"   "Ergonomic Lab Chair"  "FlexFit"  "ER-200"         "INDIVIDUALLY_TRACKED" $false $false
$tPaper   = Ensure-Type $cCons.categoryId "PP-A4"    "A4 Paper Ream"        "PaperOne" "80gsm 500s"     "QUANTITY_TRACKED"     $false $false
$tCable   = Ensure-Type $cCons.categoryId "CB-CAT6"  "Cat6 Patch Cable 2m"  "CommScope" "CAT6-2M"       "QUANTITY_TRACKED"     $false $false

Write-Host "`n[5/8] Recording acquisitions & registering inventory..." -ForegroundColor Cyan
$today = (Get-Date).ToString("yyyy-MM-dd")
$acq1 = Try-Create { Invoke-Api $mgr "POST" "/api/v1/acquisitions" @{
    acquisitionCode = "DEMO-ACQ-2026-01"; acquisitionType = "PURCHASE"; acquisitionDate = $today
    sourceDetails = "Addis Tech Solutions PLC"; notes = "Annual computing & network refresh"
    lines = @(
        @{ assetTypeId = $tLaptop.assetTypeId;  unitCost = 58000.00; currency = "ETB"; expectedQuantity = 6; initialReceivedQuantity = 6; initialDeliveryDate = $today; initialDeliveryReference = "GRN-1001" },
        @{ assetTypeId = $tDesktop.assetTypeId; unitCost = 42000.00; currency = "ETB"; expectedQuantity = 4; initialReceivedQuantity = 4; initialDeliveryDate = $today; initialDeliveryReference = "GRN-1001" },
        @{ assetTypeId = $tSwitch.assetTypeId;  unitCost = 29000.00; currency = "ETB"; expectedQuantity = 2; initialReceivedQuantity = 2; initialDeliveryDate = $today; initialDeliveryReference = "GRN-1001" }
    )
} } "Acquisition DEMO-ACQ-2026-01"

$acq2 = Try-Create { Invoke-Api $mgr "POST" "/api/v1/acquisitions" @{
    acquisitionCode = "DEMO-ACQ-2026-02"; acquisitionType = "PURCHASE"; acquisitionDate = $today
    sourceDetails = "Sheger Office Supply"; notes = "Furniture & consumables stock"
    lines = @(
        @{ assetTypeId = $tChair.assetTypeId; unitCost = 6500.00; currency = "ETB"; expectedQuantity = 4;  initialReceivedQuantity = 4;  initialDeliveryDate = $today; initialDeliveryReference = "GRN-1002" },
        @{ assetTypeId = $tPaper.assetTypeId; unitCost = 380.00;  currency = "ETB"; expectedQuantity = 80; initialReceivedQuantity = 80; initialDeliveryDate = $today; initialDeliveryReference = "GRN-1002" },
        @{ assetTypeId = $tCable.assetTypeId; unitCost = 240.00;  currency = "ETB"; expectedQuantity = 50; initialReceivedQuantity = 50; initialDeliveryDate = $today; initialDeliveryReference = "GRN-1002" }
    )
} } "Acquisition DEMO-ACQ-2026-02"

if ($acq1 -and $acq2) {
    $ltLine = ($acq1.lines | Where-Object { $_.assetTypeId -eq $tLaptop.assetTypeId })[0].acquisitionLineId
    $dtLine = ($acq1.lines | Where-Object { $_.assetTypeId -eq $tDesktop.assetTypeId })[0].acquisitionLineId
    $swLine = ($acq1.lines | Where-Object { $_.assetTypeId -eq $tSwitch.assetTypeId })[0].acquisitionLineId
    $chLine = ($acq2.lines | Where-Object { $_.assetTypeId -eq $tChair.assetTypeId })[0].acquisitionLineId
    $ppLine = ($acq2.lines | Where-Object { $_.assetTypeId -eq $tPaper.assetTypeId })[0].acquisitionLineId
    $cbLine = ($acq2.lines | Where-Object { $_.assetTypeId -eq $tCable.assetTypeId })[0].acquisitionLineId

    $regLt = Invoke-Api $mgr "POST" "/api/v1/inventory/assets" @{
        acquisitionId = $acq1.acquisitionId; acquisitionLineId = $ltLine; assetTypeId = $tLaptop.assetTypeId
        items = @(
            @{ assetTag = "DBU-LT-101"; serialNumber = "SN-DL-101"; locationId = $locStore.locationId; condition = "NEW" },
            @{ assetTag = "DBU-LT-102"; serialNumber = "SN-DL-102"; locationId = $locStore.locationId; condition = "GOOD" },
            @{ assetTag = "DBU-LT-103"; serialNumber = "SN-DL-103"; locationId = $locStore.locationId; condition = "GOOD" },
            @{ assetTag = "DBU-LT-104"; serialNumber = "SN-DL-104"; locationId = $locStore.locationId; condition = "FAIR" },
            @{ assetTag = "DBU-LT-105"; serialNumber = "SN-DL-105"; locationId = $locStore.locationId; condition = "NEW" },
            @{ assetTag = "DBU-LT-106"; serialNumber = "SN-DL-106"; locationId = $locStore.locationId; condition = "FAIR" }
        )
    }
    $regDt = Invoke-Api $mgr "POST" "/api/v1/inventory/assets" @{
        acquisitionId = $acq1.acquisitionId; acquisitionLineId = $dtLine; assetTypeId = $tDesktop.assetTypeId
        items = @(
            @{ assetTag = "DBU-DT-201"; serialNumber = "SN-HP-201"; locationId = $locStore.locationId; condition = "NEW" },
            @{ assetTag = "DBU-DT-202"; serialNumber = "SN-HP-202"; locationId = $locStore.locationId; condition = "NEW" },
            @{ assetTag = "DBU-DT-203"; serialNumber = "SN-HP-203"; locationId = $locStore.locationId; condition = "GOOD" }
        )
    }
    $regSw = Invoke-Api $mgr "POST" "/api/v1/inventory/assets" @{
        acquisitionId = $acq1.acquisitionId; acquisitionLineId = $swLine; assetTypeId = $tSwitch.assetTypeId
        items = @(
            @{ assetTag = "DBU-SW-301"; serialNumber = "SN-CS-301"; locationId = $locStore.locationId; condition = "NEW" },
            @{ assetTag = "DBU-SW-302"; serialNumber = "SN-CS-302"; locationId = $locStore.locationId; condition = "NEW" }
        )
    }
    $regCh = Invoke-Api $mgr "POST" "/api/v1/inventory/assets" @{
        acquisitionId = $acq2.acquisitionId; acquisitionLineId = $chLine; assetTypeId = $tChair.assetTypeId
        items = @(
            @{ assetTag = "DBU-CH-401"; serialNumber = "SN-CH-401"; locationId = $locStore.locationId; condition = "NEW" },
            @{ assetTag = "DBU-CH-402"; serialNumber = "SN-CH-402"; locationId = $locStore.locationId; condition = "NEW" }
        )
    }

    $paperReceipt = Invoke-Api $mgr "POST" "/api/v1/inventory/stock-receipts" @{
        acquisitionId = $acq2.acquisitionId; acquisitionLineId = $ppLine; assetTypeId = $tPaper.assetTypeId
        locationId = $locStore.locationId; quantityDelta = 80
    }
    $cableReceipt = Invoke-Api $mgr "POST" "/api/v1/inventory/stock-receipts" @{
        acquisitionId = $acq2.acquisitionId; acquisitionLineId = $cbLine; assetTypeId = $tCable.assetTypeId
        locationId = $locStore.locationId; quantityDelta = 50
    }
    $paperBucketId = $paperReceipt.bucket.bucketId

    $lt1 = $regLt.assets[0].assetId; $lt2 = $regLt.assets[1].assetId; $lt3 = $regLt.assets[2].assetId
    $lt4 = $regLt.assets[3].assetId; $lt5 = $regLt.assets[4].assetId; $lt6 = $regLt.assets[5].assetId
    $dt1 = $regDt.assets[0].assetId; $dt2 = $regDt.assets[1].assetId; $sw1 = $regSw.assets[0].assetId
    $ch1 = $regCh.assets[0].assetId

    Write-Host "`n[6/8] Creating allocations & interdepartmental transfers..." -ForegroundColor Cyan
    # Allocate lt1, lt2, dt1, sw1, ch1 to departments + 15 paper reams to CS
    Invoke-Api $mgr "POST" "/api/v1/inventory/allocations" @{
        batchCode = "DEMO-AL-01"; targetDepartmentId = $dCS.departmentId; targetLocationId = $locCsLab.locationId
        targetCustodianUserId = $uCustCs.userId; reason = "CS Lab workstation deployment"
        assetIds = @($lt1, $dt1)
    } | Out-Null
    Invoke-Api $mgr "POST" "/api/v1/inventory/allocations" @{
        batchCode = "DEMO-AL-02"; targetDepartmentId = $dEE.departmentId; targetLocationId = $locEeLab.locationId
        targetCustodianUserId = $uCustEe.userId; reason = "EE faculty & lab setup"
        assetIds = @($lt2)
    } | Out-Null
    Invoke-Api $mgr "POST" "/api/v1/inventory/allocations" @{
        batchCode = "DEMO-AL-03"; targetDepartmentId = $dLIB.departmentId; targetLocationId = $locLibRm.locationId
        targetCustodianUserId = $null; reason = "Library network & seating"
        assetIds = @($sw1, $ch1)
    } | Out-Null
    Invoke-Api $mgr "POST" "/api/v1/inventory/stock-allocations" @{
        batchCode = "DEMO-ST-01"; sourceBucketId = $paperBucketId; targetDepartmentId = $dCS.departmentId
        targetLocationId = $locCsLab.locationId; quantity = 15; reason = "Semester printing allocation"
    } | Out-Null

    # Active temporary transfer (lt1 CS -> EE, due in 7 days)
    $retDate = (Get-Date).AddDays(7).ToString("yyyy-MM-dd")
    $xf1 = Invoke-Api $custCs "POST" "/api/v1/inventory/transfers" @{
        assetId = $lt1; transferMode = "TEMPORARY"; destinationDepartmentId = $dEE.departmentId
        destinationLocationId = $locEeLab.locationId; destinationCustodianUserId = $uCustEe.userId
        expectedReturnDate = $retDate; reason = "Guest lecture hardware loan"
    }
    $xf1Det = Invoke-Api $supCs "POST" "/api/v1/inventory/transfers/$($xf1.transferId)/approve" @{ requiredParty = "SENDING_DEPARTMENT";   decision = "APPROVE"; notes = "OK"; expectedVersion = $xf1.version }
    $xf1Det = Invoke-Api $supEe "POST" "/api/v1/inventory/transfers/$($xf1Det.transfer.transferId)/approve" @{ requiredParty = "RECEIVING_DEPARTMENT"; decision = "APPROVE"; notes = "OK"; expectedVersion = $xf1Det.transfer.version }
    $xf1Det = Invoke-Api $mgr   "POST" "/api/v1/inventory/transfers/$($xf1Det.transfer.transferId)/approve" @{ requiredParty = "ASSET_MANAGER";        decision = "APPROVE"; notes = "OK"; expectedVersion = $xf1Det.transfer.version }
    $xf1Det = Invoke-Api $supCs "POST" "/api/v1/inventory/transfers/$($xf1Det.transfer.transferId)/dispatch" @{ notes = "Handed to EE"; expectedVersion = $xf1Det.transfer.version }
    $custEe = Login-Session "cust_ee" $demoPass
    Invoke-Api $custEe "POST" "/api/v1/inventory/transfers/$($xf1Det.transfer.transferId)/accept" @{ notes = "Received by EE"; expectedVersion = $xf1Det.transfer.version } | Out-Null
    # Pending transfer (lt2 EE -> CS, using CS custodian who belongs to CS)
    Invoke-Api $custEe "POST" "/api/v1/inventory/transfers" @{
        assetId = $lt2; transferMode = "PERMANENT"; destinationDepartmentId = $dCS.departmentId
        destinationLocationId = $locCsLab.locationId; destinationCustodianUserId = $uCustCs.userId
        expectedReturnDate = $null; reason = "Rebalancing faculty laptops"
    } | Out-Null

    Write-Host "`n[7/8] Creating provisioning requests across lifecycle states..." -ForegroundColor Cyan
    # 1. APPROVED + Reservation + Partial fulfillment (CS paper reams)
    $p1 = Invoke-Api $reqCs "POST" "/api/v1/provision-requests" @{
        primaryDepartmentId = $dCS.departmentId; title = "CS Exam Printing Supplies"
        justification = "Midterm & final exam sheets"
        lines = @(@{ lineKind = "CATALOGUE_TYPE"; assetTypeId = $tPaper.assetTypeId; requestedQuantity = 20; lineNotes = "Exam batch" })
    }
    $p1 = Invoke-Api $reqCs "POST" "/api/v1/provision-requests/$($p1.summary.requestId)/submit" @{ expectedVersion = $p1.summary.version; note = "Ready" }
    $p1 = Invoke-Api $supCs "POST" "/api/v1/provision-requests/$($p1.summary.requestId)/stage1-decision" @{ expectedVersion = $p1.summary.version; decision = "APPROVE"; reason = "Approved for exams" }
    $p1 = Invoke-Api $mgr   "POST" "/api/v1/provision-requests/$($p1.summary.requestId)/priority" @{ expectedVersion = $p1.summary.version; priorityRank = 1; justification = "Time-sensitive exam window" }
    $p1 = Invoke-Api $mgr   "POST" "/api/v1/provision-requests/$($p1.summary.requestId)/stage2-decision" @{ expectedVersion = $p1.summary.version; decision = "APPROVE"; reason = "Approved from pool"; lineDecisions = @() }
    $p1Line = $p1.lines[0].provisionRequestLineId
    $res1 = Invoke-Api $mgr "POST" "/api/v1/provision-requests/$($p1.summary.requestId)/lines/$p1Line/reservations" @{
        requestExpectedVersion = $p1.summary.version; reservationKind = "QUANTITY_STOCK"; sourceBucketId = $paperBucketId; quantity = 12; durationDays = 7
    }
    Invoke-Api $mgr "POST" "/api/v1/provision-requests/$($p1.summary.requestId)/lines/$p1Line/fulfillments" @{
        requestExpectedVersion = $p1.summary.version; reservationId = $res1.summary.reservationId; reservationExpectedVersion = $res1.summary.version
        fulfillmentKind = "QUANTITY_STOCK"; targetLocationId = $locCsLab.locationId; sourceBucketId = $paperBucketId; quantity = 5; notes = "Partial pickup"
    } | Out-Null

    # 2. ASSET_REVIEW with a PENDING_REVIEW proposed new Asset Type!
    $p2 = Invoke-Api $reqCs "POST" "/api/v1/provision-requests" @{
        primaryDepartmentId = $dCS.departmentId; title = "Smart Classroom Upgrade"
        justification = "New interactive projector & laptops"
        lines = @(
            @{ lineKind = "CATALOGUE_TYPE"; assetTypeId = $tLaptop.assetTypeId; requestedQuantity = 2 },
            @{ lineKind = "PROPOSED_TYPE"; proposedCategoryId = $cComp.categoryId; proposedTypeName = "4K Interactive Projector"; proposedManufacturer = "Epson"; proposedModel = "EB-L210"; proposedInventoryMode = "INDIVIDUALLY_TRACKED"; proposedSpecifications = "4500 lumens HDMI"; requestedQuantity = 1 }
        )
    }
    $p2 = Invoke-Api $reqCs "POST" "/api/v1/provision-requests/$($p2.summary.requestId)/submit" @{ expectedVersion = $p2.summary.version }
    Invoke-Api $supCs "POST" "/api/v1/provision-requests/$($p2.summary.requestId)/stage1-decision" @{ expectedVersion = $p2.summary.version; decision = "APPROVE"; reason = "Department supports upgrade" } | Out-Null

    # 3. DEPARTMENT_REVIEW request (EE)
    $p3 = Invoke-Api $reqEe "POST" "/api/v1/provision-requests" @{
        primaryDepartmentId = $dEE.departmentId; title = "EE Lab Desktops"
        justification = "Replace aging lab PCs"
        lines = @(@{ lineKind = "CATALOGUE_TYPE"; assetTypeId = $tDesktop.assetTypeId; requestedQuantity = 2 })
    }
    Invoke-Api $reqEe "POST" "/api/v1/provision-requests/$($p3.summary.requestId)/submit" @{ expectedVersion = $p3.summary.version } | Out-Null

    # 4. DRAFT request (CS)
    Invoke-Api $reqCs "POST" "/api/v1/provision-requests" @{
        primaryDepartmentId = $dCS.departmentId; title = "Draft Spare Patch Cables"
        justification = "Reserve cables for next lab term"
        lines = @(@{ lineKind = "CATALOGUE_TYPE"; assetTypeId = $tCable.assetTypeId; requestedQuantity = 10 })
    } | Out-Null

    # 5. Intentional SoD denial (generates real AUTHORIZATION_DENIAL audit entry for Audit Log Inspector!)
    $pCombo = Invoke-Api $combo "POST" "/api/v1/provision-requests" @{
        primaryDepartmentId = $dCS.departmentId; title = "SoD Self-Approval Check"
        justification = "Demonstrates combined-role SoD enforcement"
        lines = @(@{ lineKind = "CATALOGUE_TYPE"; assetTypeId = $tLaptop.assetTypeId; requestedQuantity = 1 })
    }
    $pCombo = Invoke-Api $combo "POST" "/api/v1/provision-requests/$($pCombo.summary.requestId)/submit" @{ expectedVersion = $pCombo.summary.version }
    Try-Create {
        Invoke-Api $combo "POST" "/api/v1/provision-requests/$($pCombo.summary.requestId)/stage1-decision" @{ expectedVersion = $pCombo.summary.version; decision = "APPROVE"; reason = "Self attempt" }
    } "Expected 403 SoD denial logged to audit_log" | Out-Null

    Write-Host "`n[8/8] Creating incidents, holds, maintenance tasks & disposal records..." -ForegroundColor Cyan
    # Open incident + Reviewer Hold on lt4
    $inc1 = Invoke-Api $reqCs "POST" "/api/v1/incidents" @{ assetId = $lt4; incidentType = "DAMAGED_ASSET"; incidentDate = $today; description = "Cracked hinge reported during lab session" }
    Invoke-Api $mgr "POST" "/api/v1/incidents/$($inc1.incidentId)/actions" @{ expectedVersion = $inc1.version; action = "PLACE_HOLD"; reason = "Hold pending warranty review" } | Out-Null

    # Maintenance IN_PROGRESS on lt5
    $mnt1 = Invoke-Api $mgr "POST" "/api/v1/maintenance-tasks" @{ assetId = $lt5; title = "Battery replacement"; problemDescription = "Battery drains in 15 min"; assignedTechUserId = $uTech.userId; scheduledDate = $today }
    Invoke-Api $tech "POST" "/api/v1/maintenance-tasks/$($mnt1.taskId)/actions" @{ expectedVersion = $mnt1.version; action = "START" } | Out-Null

    # Maintenance AWAITING_ASSIGNMENT on dt2
    Invoke-Api $mgr "POST" "/api/v1/maintenance-tasks" @{ assetId = $dt2; title = "BIOS update & dust cleaning"; problemDescription = "Preventive annual service"; scheduledDate = $today } | Out-Null

    # Completed disposal -> RETIRED asset (lt6) + PROPOSED disposal (lt3)
    $dspDone = Invoke-Api $mgr "POST" "/api/v1/disposals" @{ targetKind = "INDIVIDUAL_ASSET"; assetId = $lt6; disposalQuantity = 1; disposalReason = "BEYOND_REPAIR"; disposalMethod = "Certified E-Waste"; recoveryValue = 1500.00; currency = "ETB"; notes = "Liquid damage destroyed board" }
    $dspDone = Invoke-Api $adm "POST" "/api/v1/disposals/$($dspDone.disposalId)/actions" @{ expectedVersion = $dspDone.version; action = "APPROVE"; notes = "Approved write-off" }
    Invoke-Api $mgr "POST" "/api/v1/disposals/$($dspDone.disposalId)/actions" @{ expectedVersion = $dspDone.version; action = "COMPLETE"; notes = "Transferred to recycler" } | Out-Null

    Invoke-Api $mgr "POST" "/api/v1/disposals" @{ targetKind = "INDIVIDUAL_ASSET"; assetId = $lt3; disposalQuantity = 1; disposalReason = "OBSOLETE"; disposalMethod = "Institutional Auction"; recoveryValue = 8000.00; currency = "ETB"; notes = "End-of-life candidate" } | Out-Null
}

Write-Host "`n=== Demo Data Seeding Complete! ===" -ForegroundColor Green
Write-Host "Accounts ready (all using your chosen demo password):" -ForegroundColor Cyan
Write-Host "  requester_cs  (REQUESTER - CS)"
Write-Host "  requester_ee  (REQUESTER - EE)"
Write-Host "  sup_cs        (DEPARTMENT_SUPERVISOR - CS)"
Write-Host "  sup_ee        (DEPARTMENT_SUPERVISOR - EE)"
Write-Host "  cust_cs       (ASSET_CUSTODIAN - CS)"
Write-Host "  cust_ee       (ASSET_CUSTODIAN - EE)"
Write-Host "  asset_mgr     (ASSET_MANAGER - Institution-Wide)"
Write-Host "  tech_01       (TECHNICIAN)"
Write-Host "  inspector_01  (INSPECTOR)"
Write-Host "  combo_user    (REQUESTER + SUPERVISOR + ASSET_MANAGER - SoD tester)"
}
catch {
    Write-Host "`nERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
}
finally {
    if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
    if ($exitCode -ne 0) { exit $exitCode }
}
